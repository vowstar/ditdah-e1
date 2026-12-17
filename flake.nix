# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
{
  description = "DitDah-E1 tiny two-stage RV32EC core using zaozi EDSL";

  inputs = {
    zaozi.url = "github:xinpian-tech/zaozi/6124c26ba317498b5e24c75a956611597a6d568a";
    nixpkgs.follows = "zaozi/nixpkgs";
    flake-utils.follows = "zaozi/flake-utils";
    riscv-dv = {
      url = "github:google/riscv-dv/b7a0b4b0b51346a3c64f159f81ea262d867c14a9";
      flake = false;
    };
    riscv-formal = {
      url = "github:YosysHQ/riscv-formal/2aa7b4934190baeb2ef62b2de414f104b489d3cc";
      flake = false;
    };
  };

  outputs = { self, nixpkgs, flake-utils, zaozi, riscv-dv, riscv-formal }:
    flake-utils.lib.eachDefaultSystem (system:
      let
        pkgs = zaozi.legacyPackages.${system}.extend (final: prev: {
          mkMavenRepository = args:
            let
              lock = builtins.fromJSON (builtins.readFile args.lockFile);
              metadata = final.lib.filterAttrs (_: artifact:
                builtins.hasAttr "maven-metadata.xml" artifact.files
              ) lock.artifacts;
              pinned = final.lib.mapAttrs (directory: _:
                let
                  prefix = "${directory}/";
                  coordinates = final.lib.filter (path:
                    final.lib.hasPrefix prefix path
                    && !(final.lib.hasInfix "/" (final.lib.removePrefix prefix path))
                  ) (builtins.attrNames lock.artifacts);
                  versions = builtins.sort final.lib.versionOlder
                    (map (final.lib.removePrefix prefix) coordinates);
                  parts = final.lib.splitString "/" directory;
                  artifactId = final.lib.last parts;
                  groupId = final.lib.concatStringsSep "." (final.lib.init parts);
                  latest = final.lib.last versions;
                  xml = final.writeText "pinned-maven-metadata.xml" ''
                    <?xml version="1.0" encoding="UTF-8"?>
                    <metadata>
                      <groupId>${groupId}</groupId><artifactId>${artifactId}</artifactId>
                      <versioning><latest>${latest}</latest><release>${latest}</release>
                        <versions>${final.lib.concatMapStrings (version: "<version>${version}</version>") versions}</versions>
                      </versioning>
                    </metadata>
                  '';
                in final.runCommand "pinned-maven-metadata-${artifactId}" { } ''
                  install -Dm444 ${xml} "$out/${directory}/maven-metadata.xml"
                  sha1sum "$out/${directory}/maven-metadata.xml" | cut -d' ' -f1 \
                    > "$out/${directory}/maven-metadata.xml.sha1"
                  chmod 444 "$out/${directory}/maven-metadata.xml.sha1"
                ''
              ) metadata;
            # Remote version indexes change even when every selected artifact is pinned.
            in prev.mkMavenRepository (pinned // args);
        });

        minimalIsa = {
          enableC = false;
          enableZcb = false;
          enableZba = false;
          enableZmmul = false;
          enableZifencei = false;
          multiplyBitsPerCycle = 1;
          fastSmallMultiply = false;
          isolateMultiplyOperands = false;
          prefetchWindowBits = 0;
          pmpEntries = 0;
        };
        defaultIsa = minimalIsa // {
          enableZba = true;
          enableZmmul = true;
          multiplyBitsPerCycle = 4;
          fastSmallMultiply = true;
          isolateMultiplyOperands = true;
          prefetchWindowBits = 16;
        };
        isaShell = isa: ''
          ENABLE_C=${pkgs.lib.boolToString isa.enableC}
          ENABLE_ZCB=${pkgs.lib.boolToString isa.enableZcb}
          ENABLE_ZBA=${pkgs.lib.boolToString isa.enableZba}
          ENABLE_ZMMUL=${pkgs.lib.boolToString isa.enableZmmul}
          ENABLE_ZIFENCEI=${pkgs.lib.boolToString isa.enableZifencei}
          MULTIPLY_BITS=${toString isa.multiplyBitsPerCycle}
          FAST_SMALL_MULTIPLY=${pkgs.lib.boolToString isa.fastSmallMultiply}
          ISOLATE_MULTIPLY=${pkgs.lib.boolToString isa.isolateMultiplyOperands}
          PREFETCH_BITS=${toString isa.prefetchWindowBits}
          PMP_ENTRIES=${toString isa.pmpEntries}
        '';
        ditdah_e1Config = defaultIsa // {
          resetVector = 0;
          enableTrace = false;
          enableFormalLayers = false;
          enableJtag = false;
          jtagIdcode = 1;
          enableDft = false;
          enableWarmReset = false;
          enableBootStraps = false;
          enableNmi = false;
          enableAonClock = false;
        };

        # yosys-slang frontend, statically linked against vendored slang/fmt.
        # Provides read_slang so the formal flow can resolve CIRCT layer-bound
        # DV probe XMRs in the generated DitDahE1.sv.
        yosys-slang = pkgs.stdenv.mkDerivation {
          pname = "yosys-slang";
          version = "3251530";
          src = pkgs.fetchgit {
            url = "https://github.com/povik/yosys-slang";
            rev = "3251530961e0e8a8054098c9bb8376474958944a";
            fetchSubmodules = true;
            hash = "sha256-e3DPddB5dQeA7EvUxO5wl7GwhI6bSoAulADl2MDIk70=";
          };
          nativeBuildInputs = [ pkgs.cmake pkgs.pkg-config pkgs.python3 ];
          buildInputs = [ pkgs.yosys ];
          dontUseCmakeConfigure = true;
          buildPhase = ''
            runHook preBuild
            cmake -S . -B build \
              -DYOSYS_CONFIG=${pkgs.yosys}/bin/yosys-config \
              -DCMAKE_BUILD_TYPE=Release \
              -DSLANG_INCLUDE_TESTS=OFF \
              -DSLANG_USE_CPPTRACE=OFF \
              -DBUILD_TESTING=OFF
            cmake --build build -j$NIX_BUILD_CORES
            runHook postBuild
          '';
          installPhase = ''
            runHook preInstall
            mkdir -p $out/lib
            cp build/slang.so $out/lib/slang.so
            runHook postInstall
          '';
        };
        slangSo = "${yosys-slang}/lib/slang.so";

        zaoziSyntheke = pkgs.zaozi.zaozi-assembly.overrideAttrs (_: {
          name = "zaozi-syntheke-stdlib";
          src = zaozi;
          buildPhase = ''
            mill --no-daemon --offline 'syntheke.zaoziBackend.assembly'
            mill --no-daemon --offline 'stdlib.jar'
          '';
          installPhase = ''
            mkdir -p $out/share/java
            stdlibJar=$(find out/stdlib/jar.dest -maxdepth 1 -name '*.jar' | head -n 1)
            add-determinism -j $NIX_BUILD_CORES \
              out/syntheke/zaoziBackend/assembly.dest/out.jar \
              "$stdlibJar"
            mv out/syntheke/zaoziBackend/assembly.dest/out.jar $out/share/java/elaborator.jar
            mv "$stdlibJar" $out/share/java/stdlib.jar
          '';
        });
        zaozi-jar = "${zaoziSyntheke}/share/java/elaborator.jar";
        stdlib-jar = "${zaoziSyntheke}/share/java/stdlib.jar";
        javaLibraryPath = "${pkgs.circt-install}/lib:${pkgs.mlir-install}/lib";

        commonScalaCompileArgs = pkgs.lib.escapeShellArgs [
          "--server=false"
          "--java-home" "${pkgs.jdk25}"
          "--extra-jars" zaozi-jar
          "--extra-jars" stdlib-jar
          "--scala-version" "3.8.4"
          "-O=-experimental"
        ];

        commonScalaArgs = pkgs.lib.escapeShellArgs [
          "--server=false"
          "--java-home" "${pkgs.jdk25}"
          "--extra-jars" zaozi-jar
          "--extra-jars" stdlib-jar
          "--scala-version" "3.8.4"
          "-O=-experimental"
          "--java-opt" "--enable-native-access=ALL-UNNAMED"
          "--java-opt" "--enable-preview"
          "--java-opt" "-Djava.library.path=${javaLibraryPath}"
        ];

        runScala = pkgs.writeShellScript "run-ditdah-e1-scala" ''
          set -euo pipefail
          if [ "$#" -ge 4 ] && [ "$1" = "--main-class" ] && [ -d "$3" ] && [ "$4" = "--" ]; then
            mainClass="$2"
            srcDir="$3"
            shift 4
            cacheBase="''${DITDAH_E1_SCALA_CACHE:-''${XDG_CACHE_HOME:-''${HOME:-/tmp}/.cache}/ditdah-e1-scala}"
            mkdir -p "$cacheBase"
            srcHash=$(
              {
                printf '%s\n' "${pkgs.scala-cli}" ${commonScalaCompileArgs}
                (cd "$srcDir" && ${pkgs.findutils}/bin/find . -type f -name '*.scala' -print0 \
                  | ${pkgs.coreutils}/bin/sort -z \
                  | ${pkgs.findutils}/bin/xargs -0 ${pkgs.coreutils}/bin/sha256sum)
              } | ${pkgs.coreutils}/bin/sha256sum | ${pkgs.coreutils}/bin/cut -c1-24
            )
            entryDir="$cacheBase/$srcHash"
            lockFile="$cacheBase/$srcHash.lock"
            if [ ! -f "$entryDir/ready" ]; then
              (
                ${pkgs.util-linux}/bin/flock 9
                if [ ! -f "$entryDir/ready" ]; then
                  rm -rf "$entryDir"
                  mkdir -p "$entryDir/ws"
                  trap 'if [ ! -f "$entryDir/ready" ]; then rm -rf "$entryDir"; fi' EXIT
                  ${pkgs.scala-cli}/bin/scala-cli compile --print-classpath ${commonScalaCompileArgs} --workspace "$entryDir/ws" "$srcDir" | ${pkgs.coreutils}/bin/tail -n 1 > "$entryDir/cp.txt"
                  test -s "$entryDir/cp.txt"
                  touch "$entryDir/ready"
                fi
              ) 9>"$lockFile"
            fi
            cpStr=$(<"$entryDir/cp.txt")
            exec ${pkgs.jdk25}/bin/java \
              --enable-native-access=ALL-UNNAMED \
              --enable-preview \
              -Djava.library.path=${javaLibraryPath} \
              -cp "$cpStr" \
              "$mainClass" "$@"
          fi
          work_dir=$(mktemp -d)
          trap 'rm -rf "$work_dir"' EXIT
          ${pkgs.scala-cli}/bin/scala-cli run ${commonScalaArgs} --workspace "$work_dir" "$@"
        '';

        mkFirtoolArgs = locationInfoStyle: pkgs.lib.escapeShellArgs [
          "--split-verilog"
          "-disable-all-randomization"
          "-g"
          "--emit-hgldd"
          "--lowering-options=noAlwaysComb,disallowLocalVariables,disallowPackedArrays,emittedLineLength=160,verifLabels,explicitBitcast,locationInfoStyle=${locationInfoStyle},maximumNumberOfTermsPerExpression=24,disallowExpressionInliningInPorts,caseInsensitiveKeywords"
        ];
        firtoolArgs = mkFirtoolArgs "wrapInAtSquareBracket";
        releaseFirtoolArgs = mkFirtoolArgs "none";

        pythonEnv = pkgs.python313.withPackages (ps:
          let
            pythonJsonschemaObjects = ps.buildPythonPackage rec {
              pname = "python-jsonschema-objects";
              version = "0.5.7";
              format = "wheel";
              src = pkgs.fetchurl {
                url = "https://files.pythonhosted.org/packages/5f/c8/8687dcf8cd09b8c76da19ce96cd6cdfe10fba042d3bfdd9f002462fadcf5/python_jsonschema_objects-${version}-py2.py3-none-any.whl";
                hash = "sha256-W0W353bLnMhiVnIeECQA2i/pICH4qVZqVwwdChXEBl0=";
              };
              propagatedBuildInputs = [
                ps.inflection
                ps.markdown
                ps.jsonschema
              ];
              doCheck = false;
            };
            pyboolector = ps.buildPythonPackage rec {
              pname = "pyboolector";
              version = "3.2.4.19342042739";
              format = "wheel";
              src = pkgs.fetchurl {
                url = "https://files.pythonhosted.org/packages/f1/41/1352b6495268d39d77e6d2c672f05253429e63fc7d8a2266c1cab024a56a/pyboolector-${version}-cp313-cp313-manylinux_2_34_x86_64.whl";
                hash = "sha256-p4X8G4CfXECEar3zkUuwbg5EdpMhzzAyNCOZ17fX6zE=";
              };
              nativeBuildInputs = [ pkgs.autoPatchelfHook ];
              buildInputs = [ pkgs.stdenv.cc.cc.lib ];
              doCheck = false;
            };
            pyucis = ps.buildPythonPackage rec {
              pname = "pyucis";
              version = "0.1.4";
              format = "wheel";
              src = pkgs.fetchurl {
                url = "https://files.pythonhosted.org/packages/4f/e8/5a97731f2eef2a1fcda1927411611684859bd3a62a654c73ed0f67c91ba7/pyucis-${version}-py2.py3-none-any.whl";
                hash = "sha256-d7+j7U6sipjZyDXLaRukypCmI3XIlkIkCdFmZWwlUqA=";
              };
              propagatedBuildInputs = [
                ps.lxml
                pythonJsonschemaObjects
                ps.jsonschema
                ps.pyyaml
                ps.mcp
              ];
              doCheck = false;
            };
            pyvsc = ps.buildPythonPackage rec {
              pname = "pyvsc";
              version = "0.9.4.25837897616";
              format = "wheel";
              src = pkgs.fetchurl {
                url = "https://files.pythonhosted.org/packages/1e/2d/288b98263cb8b86194ce75ad8ab823521f21462c28af1c168c29f76b74e2/pyvsc-${version}-py2.py3-none-any.whl";
                hash = "sha256-koKJ+CP2ct2TBm7OrhbF44gzG6gOos8mqo9y55PvODY=";
              };
              propagatedBuildInputs = [
                pyboolector
                pyucis
                ps.toposort
              ];
              doCheck = false;
            };
          in with ps; [
            bitstring
            cocotb
            pandas
            pytest
            pyvsc
            pyyaml
            tabulate
          ]);

        buildScript = pkgs.writeShellScriptBin "build-ditdah-e1" ''
          set -euo pipefail

          JAVA_LIBRARY_PATH="${javaLibraryPath}"
          OUTPUT_DIR="''${OUTPUT_DIR:-$PWD/result}"
          ENABLE_TRACE="''${DITDAH_E1_ENABLE_TRACE:-${if ditdah_e1Config.enableTrace then "true" else "false"}}"
          ${isaShell defaultIsa}
          for option in "$@"; do
            if [[ "$option" == --minimal ]]; then
              ${isaShell minimalIsa}
              break
            fi
          done
          ENABLE_JTAG="''${DITDAH_E1_ENABLE_JTAG:-${if ditdah_e1Config.enableJtag then "true" else "false"}}"
          JTAG_IDCODE="${toString ditdah_e1Config.jtagIdcode}"
          ENABLE_FORMAL_LAYERS="''${DITDAH_E1_ENABLE_FORMAL_LAYERS:-${if ditdah_e1Config.enableFormalLayers then "true" else "false"}}"
          ENABLE_DFT="''${DITDAH_E1_ENABLE_DFT:-${if ditdah_e1Config.enableDft then "true" else "false"}}"
          ENABLE_WARM_RESET="''${DITDAH_E1_ENABLE_WARM_RESET:-${if ditdah_e1Config.enableWarmReset then "true" else "false"}}"
          ENABLE_BOOT_STRAPS="''${DITDAH_E1_ENABLE_BOOT_STRAPS:-${if ditdah_e1Config.enableBootStraps then "true" else "false"}}"
          ENABLE_NMI="''${DITDAH_E1_ENABLE_NMI:-${if ditdah_e1Config.enableNmi then "true" else "false"}}"
          ENABLE_AON_CLOCK="''${DITDAH_E1_ENABLE_AON_CLOCK:-${if ditdah_e1Config.enableAonClock then "true" else "false"}}"

          while [ "$#" -gt 0 ]; do
            case "$1" in
              --minimal) ;;
              --no-zba) ENABLE_ZBA=false ;;
              --no-zmmul) ENABLE_ZMMUL=false ;;
              --no-fast-small-multiply) FAST_SMALL_MULTIPLY=false ;;
              --no-isolate-multiply-operands) ISOLATE_MULTIPLY=false ;;
              --c)
                ENABLE_C=true
                ;;
              --no-c)
                ENABLE_C=false
                ENABLE_ZCB=false
                ;;
              --zcb)
                ENABLE_C=true
                ENABLE_ZCB=true
                ;;
              --no-zcb)
                ENABLE_ZCB=false
                ;;
              --pmp-entries)
                shift
                case "''${1:-}" in
                  0|4|8) PMP_ENTRIES="$1" ;;
                  *) echo "expected --pmp-entries 0, 4 or 8" >&2; exit 2 ;;
                esac
                ;;
              --prefetch-window-bits)
                shift
                PREFETCH_BITS="''${1:?expected a window size in address bits}"
                ;;
              --fast-small-multiply)
                FAST_SMALL_MULTIPLY=true
                ;;
              --isolate-multiply-operands)
                ISOLATE_MULTIPLY=true
                ;;
              --multiply-bits)
                shift
                case "''${1:-}" in
                  1|2|4) MULTIPLY_BITS="$1" ;;
                  *) echo "expected --multiply-bits 1, 2 or 4" >&2; exit 2 ;;
                esac
                ;;
              --zba)
                ENABLE_ZBA=true
                ;;
              --zmmul)
                ENABLE_ZMMUL=true
                ;;
              --zifencei)
                ENABLE_ZIFENCEI=true
                ;;
              --trace)
                ENABLE_TRACE=true
                ;;
              --no-trace)
                ENABLE_TRACE=false
                ;;
              --jtag)
                ENABLE_JTAG=true
                ;;
              --jtag-idcode)
                if [[ $# -lt 2 || ! "$2" =~ ^(0[xX][0-9A-Fa-f]{1,8}|[0-9]{1,10})$ ]]; then
                  echo "--jtag-idcode requires a 32-bit decimal or hexadecimal value" >&2
                  exit 2
                fi
                shift
                case "$1" in
                  0x*|0X*) JTAG_IDCODE=$((16#''${1:2})) ;;
                  *) JTAG_IDCODE=$((10#$1)) ;;
                esac
                ;;
              --formal-layers)
                ENABLE_FORMAL_LAYERS=true
                ;;
              --no-formal-layers)
                ENABLE_FORMAL_LAYERS=false
                ;;
              --no-jtag)
                ENABLE_JTAG=false
                ;;
              --dft)
                ENABLE_DFT=true
                ;;
              --no-dft)
                ENABLE_DFT=false
                ;;
              --warm-reset)
                ENABLE_WARM_RESET=true
                ;;
              --no-warm-reset)
                ENABLE_WARM_RESET=false
                ;;
              --boot-straps)
                ENABLE_BOOT_STRAPS=true
                ;;
              --no-boot-straps)
                ENABLE_BOOT_STRAPS=false
                ;;
              --nmi)
                ENABLE_NMI=true
                ;;
              --no-nmi)
                ENABLE_NMI=false
                ;;
              --aon-clock)
                ENABLE_AON_CLOCK=true
                ;;
              --no-aon-clock)
                ENABLE_AON_CLOCK=false
                ;;
              --help)
                cat <<'EOF'
Usage: build-ditdah-e1 [--minimal] [--c|--no-c] [--zcb|--no-zcb] [--pmp-entries 0|4|8] [--zifencei] [--zba|--no-zba] [--zmmul|--no-zmmul] [--multiply-bits 1|2|4] [--fast-small-multiply|--no-fast-small-multiply] [--isolate-multiply-operands|--no-isolate-multiply-operands] [--prefetch-window-bits N] [--trace|--no-trace] [--formal-layers|--no-formal-layers] [--jtag|--no-jtag] [--jtag-idcode ID] [--dft|--no-dft] [--warm-reset|--no-warm-reset] [--boot-straps|--no-boot-straps] [--nmi|--no-nmi] [--aon-clock|--no-aon-clock]

Generate DitDahE1 Verilog into OUTPUT_DIR, defaulting to ./result.
Default: Zba, Zmmul and a 64 KiB prefetch window. Use --c for Zca. --minimal disables all
optional ISA and fetch features. Individual flags override the selected profile.
Use --prefetch-window-bits 0 to disable prefetch on its own.
The default production build omits architectural trace ports. Use --trace
or DITDAH_E1_ENABLE_TRACE=1 for RTL simulation, trace comparison, and RVFI.
Use --formal-layers or DITDAH_E1_ENABLE_FORMAL_LAYERS=1 to emit separated
Formal/{Assume,Safety,Cover,Liveness} SVA collateral.
The default build omits JTAG ports and debug logic. Use --jtag or
DITDAH_E1_ENABLE_JTAG=1 to generate the optional debug configuration.
EOF
                exit 0
                ;;
              *)
                echo "unknown build-ditdah-e1 option: $1" >&2
                exit 2
                ;;
            esac
            shift
          done

          case "$ENABLE_TRACE" in
            1|true|TRUE|yes|YES|on|ON)
              ENABLE_TRACE=true
              ;;
            0|false|FALSE|no|NO|off|OFF)
              ENABLE_TRACE=false
              ;;
            *)
              echo "invalid DITDAH_E1_ENABLE_TRACE value: $ENABLE_TRACE" >&2
              exit 2
              ;;
          esac

          case "$ENABLE_JTAG" in
            1|true|TRUE|yes|YES|on|ON)
              ENABLE_JTAG=true
              ;;
            0|false|FALSE|no|NO|off|OFF)
              ENABLE_JTAG=false
              ;;
            *)
              echo "invalid DITDAH_E1_ENABLE_JTAG value: $ENABLE_JTAG" >&2
              exit 2
              ;;
          esac

          case "$ENABLE_FORMAL_LAYERS" in
            1|true|TRUE|yes|YES|on|ON)
              ENABLE_FORMAL_LAYERS=true
              ;;
            0|false|FALSE|no|NO|off|OFF)
              ENABLE_FORMAL_LAYERS=false
              ;;
            *)
              echo "invalid DITDAH_E1_ENABLE_FORMAL_LAYERS value: $ENABLE_FORMAL_LAYERS" >&2
              exit 2
              ;;
          esac

          mkdir -p "$OUTPUT_DIR"
          OUTPUT_DIR=$(realpath "$OUTPUT_DIR")

          echo "=== Building DitDahE1 with zaozi ==="
          echo "OUTPUT_DIR: $OUTPUT_DIR"
          echo "ENABLE_TRACE: $ENABLE_TRACE"
          echo "ENABLE_FORMAL_LAYERS: $ENABLE_FORMAL_LAYERS"
          echo "ENABLE_JTAG: $ENABLE_JTAG"

          source_dir=$(realpath ditdah_e1/src)
          work_dir=$(mktemp -d)
          trap 'rm -rf "$work_dir"' EXIT
          cd "$work_dir"

          ${runScala} \
            --main-class com.vowstar.ditdah.e1.DitDahE1Module \
            "$source_dir" -- config "$OUTPUT_DIR/ditdah_e1_config.json" \
            --resetVector ${toString ditdah_e1Config.resetVector} \
            --enableTrace "$ENABLE_TRACE" \
            --enableC "$ENABLE_C" \
            --enableZcb "$ENABLE_ZCB" \
            --pmpEntries "$PMP_ENTRIES" \
            --prefetchWindowBits "$PREFETCH_BITS" \
            --fastSmallMultiply "$FAST_SMALL_MULTIPLY" \
            --isolateMultiplyOperands "$ISOLATE_MULTIPLY" \
            --multiplyBitsPerCycle "$MULTIPLY_BITS" \
            --enableZba "$ENABLE_ZBA" \
            --enableZmmul "$ENABLE_ZMMUL" \
            --enableZifencei "$ENABLE_ZIFENCEI" \
            --enableJtag "$ENABLE_JTAG" \
            --enableFormalLayers "$ENABLE_FORMAL_LAYERS" \
            --jtagIdcode "$JTAG_IDCODE" \
            --enableDft "$ENABLE_DFT" \
            --enableWarmReset "$ENABLE_WARM_RESET" \
            --enableBootStraps "$ENABLE_BOOT_STRAPS" \
            --enableNmi "$ENABLE_NMI" \
            --enableAonClock "$ENABLE_AON_CLOCK"

          ${runScala} \
            --main-class com.vowstar.ditdah.e1.DitDahE1Module \
            "$source_dir" -- design "$OUTPUT_DIR/ditdah_e1_config.json"

          MLIRBC_FILE=$(ls DitDahE1.mlirbc 2>/dev/null | head -1)

          if [ -z "$MLIRBC_FILE" ]; then
            echo "Error: no DitDahE1 .mlirbc file generated"
            exit 1
          fi

          ${pkgs.circt-install}/bin/firld DitDahE1*.mlirbc \
            --base-circuit DitDahE1 \
            --no-mangle \
            --emit-bytecode \
            -o DitDahE1-linked.mlirbc

          FIRTOOL_EXTRA_ARGS=()
          if [ "$ENABLE_FORMAL_LAYERS" = "true" ]; then
            FIRTOOL_EXTRA_ARGS+=(--verification-flavor=sva)
          fi

          ${pkgs.circt-install}/bin/firtool DitDahE1-linked.mlirbc \
            ${firtoolArgs} \
            "''${FIRTOOL_EXTRA_ARGS[@]}" \
            --hgldd-output-dir="$OUTPUT_DIR" \
            -o "$OUTPUT_DIR"

          rm -f DitDahE1*.mlirbc

          # Separate Formal-layer SVA collateral into $OUTPUT_DIR/formal/ so
          # simulation RTL filelists never include formal assertions.
          rm -rf "$OUTPUT_DIR/formal"
          if [ "$ENABLE_FORMAL_LAYERS" = "true" ]; then
            mkdir -p "$OUTPUT_DIR/formal"
            shopt -s nullglob
            for f in "$OUTPUT_DIR"/*_Formal*.sv "$OUTPUT_DIR"/layers-*-Formal*.sv "$OUTPUT_DIR"/*_Formal*.dd; do
              mv "$f" "$OUTPUT_DIR/formal/"
            done
            (
              cd "$OUTPUT_DIR/formal"
              ls -1 *.sv 2>/dev/null | LC_ALL=C sort > filelist.f || true
              grep -E '_Formal\.sv$' filelist.f > base.f || rm -f base.f
              for pair in "safety:Formal_Safety|Formal-Safety" "assume:Formal_Assume|Formal-Assume" "cover:Formal_Cover|Formal-Cover" "liveness:Formal_Liveness|Formal-Liveness"; do
                name="''${pair%%:*}"
                pat="''${pair#*:}"
                if grep -E "$pat" filelist.f > "$name.tmp"; then
                  { [ -f base.f ] && cat base.f; cat "$name.tmp"; } > "$name.f"
                fi
                rm -f "$name.tmp"
              done
            )
            shopt -u nullglob
          else
            rm -f "$OUTPUT_DIR"/*_Formal*.sv "$OUTPUT_DIR"/layers-*-Formal*.sv "$OUTPUT_DIR"/*_Formal*.dd
          fi
          if [ -f "$OUTPUT_DIR"/filelist.f ]; then
            ${pkgs.gnugrep}/bin/grep -v -E '_Formal|-Formal' \
              "$OUTPUT_DIR"/filelist.f > "$OUTPUT_DIR"/filelist.f.tmp \
              && mv "$OUTPUT_DIR"/filelist.f.tmp "$OUTPUT_DIR"/filelist.f || true
          fi

          # The DV trace surface always lowers to separate layer("DV") bind
          # collateral, never into the DitDahE1 main module. The production
          # (--no-trace) deliverable is the lone trace-free core; verification
          # (--trace) keeps the bind collateral for cocotb and the formal flow.
          if [ "$ENABLE_TRACE" != "true" ]; then
            rm -f "$OUTPUT_DIR"/*_DV.sv \
                  "$OUTPUT_DIR"/layers-*-DV.sv \
                  "$OUTPUT_DIR"/ref_*.sv \
                  "$OUTPUT_DIR"/*_DV.dd
            if [ -f "$OUTPUT_DIR"/filelist.f ]; then
              ${pkgs.gnugrep}/bin/grep -v -E '_DV\.sv|-DV\.sv' \
                "$OUTPUT_DIR"/filelist.f > "$OUTPUT_DIR"/filelist.f.tmp \
                && mv "$OUTPUT_DIR"/filelist.f.tmp "$OUTPUT_DIR"/filelist.f || true
            fi
          fi

          echo "=== Verilog generated in: $OUTPUT_DIR ==="
        '';

        synthekeScript = pkgs.writeShellScriptBin "syntheke-ditdah-e1" ''
          set -euo pipefail
          source_dir=$(realpath ditdah_e1/src)
          exec ${runScala} \
            --main-class com.vowstar.ditdah.e1.DitDahE1SynthekeSocMain \
            "$source_dir" -- "$@"
        '';

        buildSynthekeScript = pkgs.writeShellScriptBin "build-ditdah-e1-syntheke" ''
          set -euo pipefail
          OUTPUT_DIR="''${OUTPUT_DIR:-$PWD/result/syntheke}"
          TOP_MODULE="DitDahE1SynthekeSoc"
          ENABLE_FORMAL_LAYERS=false
          KEEP_DV_COLLATERAL=false
          ARGS=()
          while [ "$#" -gt 0 ]; do
            case "$1" in
              --output)
                shift
                OUTPUT_DIR="''${1:?expected output directory}"
                ;;
              --top)
                shift
                TOP_MODULE="''${1:?expected top module name}"
                ARGS+=(--top "$TOP_MODULE")
                ;;
              --formal-layers)
                ENABLE_FORMAL_LAYERS=true
                ARGS+=(--formal-layers)
                ;;
              --verify-probe-contract)
                KEEP_DV_COLLATERAL=true
                ARGS+=(--verify-probe-contract)
                ;;
              *)
                ARGS+=("$1")
                ;;
            esac
            shift
          done

          mkdir -p "$OUTPUT_DIR"
          OUTPUT_DIR=$(realpath "$OUTPUT_DIR")
          MLIR_DIR="$OUTPUT_DIR/mlirbc"
          RTL_DIR="$OUTPUT_DIR/rtl"
          rm -rf "$MLIR_DIR" "$RTL_DIR"
          mkdir -p "$MLIR_DIR" "$RTL_DIR"

          ${synthekeScript}/bin/syntheke-ditdah-e1 \
            --mode elaborate \
            --output "$OUTPUT_DIR" \
            "''${ARGS[@]}"

          ${pkgs.circt-install}/bin/firld "$MLIR_DIR/$TOP_MODULE"/*.mlirbc \
            --base-circuit "$TOP_MODULE" \
            --no-mangle \
            --emit-bytecode \
            -o "$MLIR_DIR/$TOP_MODULE-linked.mlirbc"

          FIRTOOL_EXTRA_ARGS=()
          if [ "$ENABLE_FORMAL_LAYERS" = "true" ]; then
            FIRTOOL_EXTRA_ARGS+=(--verification-flavor=sva)
          fi

          ${pkgs.circt-install}/bin/firtool "$MLIR_DIR/$TOP_MODULE-linked.mlirbc" \
            ${firtoolArgs} \
            "''${FIRTOOL_EXTRA_ARGS[@]}" \
            --hgldd-output-dir="$RTL_DIR" \
            -o "$RTL_DIR"

          if [ "$ENABLE_FORMAL_LAYERS" = "true" ]; then
            mkdir -p "$RTL_DIR/formal"
            shopt -s nullglob
            for f in "$RTL_DIR"/*_Formal*.sv "$RTL_DIR"/layers-*-Formal*.sv "$RTL_DIR"/*_Formal*.dd; do
              mv "$f" "$RTL_DIR/formal/"
            done
            (
              cd "$RTL_DIR/formal"
              ls -1 *.sv 2>/dev/null | LC_ALL=C sort > filelist.f || true
              grep -E '_Formal\.sv$' filelist.f > base.f || rm -f base.f
              for pair in "safety:Formal_Safety|Formal-Safety" "assume:Formal_Assume|Formal-Assume" "cover:Formal_Cover|Formal-Cover" "liveness:Formal_Liveness|Formal-Liveness"; do
                name="''${pair%%:*}"
                pat="''${pair#*:}"
                if grep -E "$pat" filelist.f > "$name.tmp"; then
                  { [ -f base.f ] && cat base.f; cat "$name.tmp"; } > "$name.f"
                fi
                rm -f "$name.tmp"
              done
            )
            shopt -u nullglob
          fi
          if [ "$KEEP_DV_COLLATERAL" != "true" ]; then
            rm -f "$RTL_DIR"/*_DV.sv \
                  "$RTL_DIR"/layers-*-DV.sv \
                  "$RTL_DIR"/ref_*.sv \
                  "$RTL_DIR"/*_DV.dd
          fi
          if [ -f "$RTL_DIR"/filelist.f ]; then
            if [ "$KEEP_DV_COLLATERAL" != "true" ]; then
              ${pkgs.gnugrep}/bin/grep -v -E '_Formal|-Formal|_DV\.sv|-DV\.sv' \
                "$RTL_DIR"/filelist.f > "$RTL_DIR"/filelist.f.tmp \
                && mv "$RTL_DIR"/filelist.f.tmp "$RTL_DIR"/filelist.f || true
            else
              ${pkgs.gnugrep}/bin/grep -v -E '_Formal|-Formal' \
                "$RTL_DIR"/filelist.f > "$RTL_DIR"/filelist.f.tmp \
                && mv "$RTL_DIR"/filelist.f.tmp "$RTL_DIR"/filelist.f || true
            fi
          fi

          echo "=== Syntheke Verilog generated in: $RTL_DIR ==="
        '';

        riscvDvPythonCompat = pkgs.runCommand "riscv-dv-python-compat" { } ''
          mkdir -p "$out"
          cat > "$out/imp.py" <<'PY'
from importlib import reload
PY
        '';

        riscvDvScript = pkgs.writeShellScriptBin "riscv-dv" ''
          set -euo pipefail
          if [ "''${1:-}" = "--path" ]; then
            echo "${riscv-dv}"
            exit 0
          fi
          if [ "''${1:-}" = "--version" ]; then
            echo "riscv-dv b7a0b4b0b51346a3c64f159f81ea262d867c14a9"
            exit 0
          fi
          export PYTHONDONTWRITEBYTECODE=1
          export PYTHONPATH="$PWD/test/riscv_dv/pygen_overlay:${riscvDvPythonCompat}:${riscv-dv}/pygen:''${PYTHONPATH:-}"
          exec ${pythonEnv}/bin/python3 ${riscv-dv}/run.py "$@"
        '';

        riscvDvRunPyScript = pkgs.writeShellScriptBin "run.py" ''
          set -euo pipefail
          exec ${riscvDvScript}/bin/riscv-dv "$@"
        '';

        riscvFormalScript = pkgs.writeShellScriptBin "riscv-formal" ''
          set -euo pipefail
          if [ "''${1:-}" = "--path" ]; then
            echo "${riscv-formal}"
            exit 0
          fi
          if [ "''${1:-}" = "--version" ]; then
            echo "riscv-formal 2aa7b4934190baeb2ef62b2de414f104b489d3cc"
            exit 0
          fi
          if [ "''${1:-}" = "--help" ] || [ "$#" -eq 0 ]; then
            cat <<'EOF'
Usage: riscv-formal --path
       riscv-formal --version
       riscv-formal genchecks [args...]

Wrapper for the pinned YosysHQ/riscv-formal source tree in this dev shell.
EOF
            exit 0
          fi
          if [ "$1" = "genchecks" ]; then
            shift
            exec ${pythonEnv}/bin/python3 ${riscv-formal}/checks/genchecks.py "$@"
          fi
          echo "unknown riscv-formal wrapper command: $1" >&2
          exit 2
        '';

        rtlShellEnv = {
          CIRCT_INSTALL_PATH = pkgs.circt-install;
          MLIR_INSTALL_PATH = pkgs.mlir-install;
          JEXTRACT_INSTALL_PATH = pkgs.jextract;
          JAVA_TOOL_OPTIONS = "--enable-preview -Djextract.decls.per.header=65535";
          RISCV_PREFIX = "riscv32-none-elf-";
          ZAOZI_JAR = zaozi-jar;
          ZAOZI_STDLIB_JAR = stdlib-jar;
        };

        rtlShellHook = ''
          export PATH="${pythonEnv}/bin:${pkgs.pkgsCross.riscv32-embedded.stdenv.cc}/bin:${pkgs.pkgsCross.riscv32-embedded.buildPackages.binutils}/bin:$PATH"
          echo "========================================"
          echo "DitDahE1 Zaozi Development Environment"
          echo "========================================"
          echo "Build Verilog:  build-ditdah-e1"
          echo "Run tests:      cd test/test_ditdah_e1 && make"
          echo "========================================"
        '';

        mkRtlShell = buildInputs: extraEnv: pkgs.mkShell {
          inherit buildInputs;
          env = rtlShellEnv // extraEnv;
          shellHook = rtlShellHook;
        };

        smokeBuildInputs = [
          buildScript
          synthekeScript
          buildSynthekeScript
          pkgs.scala-cli
          pkgs.circt-install
          pkgs.mlir-install
          pkgs.jextract
          pkgs.pkgsCross.riscv32-embedded.stdenv.cc
          pkgs.pkgsCross.riscv32-embedded.buildPackages.binutils
          pythonEnv
        ];

        fullBuildInputs = smokeBuildInputs ++ [
          pkgs.iverilog
          pkgs.openocd
          pkgs.pkgsCross.riscv32-embedded.buildPackages.gdb
          pkgs.verilator
          pkgs.lz4
          pkgs.zlib
          pkgs.yosys
          yosys-slang
          pkgs.z3
        ];

        ciEvidenceBuildInputs = [
          pkgs.gh
          pythonEnv
        ];

        releaseBuildInputs = [
          pythonEnv
          pkgs.iverilog
          pkgs.verilator
          pkgs.lz4
          pkgs.zlib
          pkgs.reuse
        ];

        defaultBuildInputs = [
          buildScript
          synthekeScript
          buildSynthekeScript
          riscvDvScript
          riscvDvRunPyScript
          riscvFormalScript
          pkgs.scala-cli
          pkgs.circt-install
          pkgs.mlir-install
          pkgs.jextract
          pkgs.mill
          pkgs.iverilog
          pkgs.openocd
          pkgs.pkgsCross.riscv32-embedded.buildPackages.gdb
          pkgs.verilator
          pkgs.lz4
          pkgs.zlib
          pkgs.yosys
          yosys-slang
          pkgs.z3
          pkgs.spike
          pkgs.sail-riscv
          pkgs.pkgsCross.riscv32-embedded.stdenv.cc
          pkgs.pkgsCross.riscv32-embedded.buildPackages.binutils
          pythonEnv
        ];

        scoreScript = pkgs.writeShellApplication {
          name = "score-ditdah-e1";
          runtimeInputs = [
            buildScript
            pkgs.scala-cli
            pkgs.circt-install
            pkgs.mlir-install
            pkgs.jextract
            pkgs.pkgsCross.riscv32-embedded.stdenv.cc
            pkgs.pkgsCross.riscv32-embedded.buildPackages.binutils
            pkgs.verilator
            pkgs.lz4
            pkgs.zlib
            pythonEnv
          ];
          text = ''
            build-ditdah-e1 --no-trace
            python3 scripts/run_bench_sim.py --isa rv32e_zba_zmmul --pipelined-reads "$@"
          '';
        };

        mkRtlPackage = { name, config ? { } }:
          let
            releaseConfig = ditdah_e1Config // config;
          in
          pkgs.runCommand "ditdah-e1-verilog-${name}" {
            nativeBuildInputs = [
              pkgs.scala-cli
              pkgs.circt-install
              pkgs.mlir-install
              (pkgs.mkMavenRepository { lockFile = "${zaozi}/mtf.lock.json"; })
            ];
            JAVA_TOOL_OPTIONS = "--enable-preview";
          } ''
            mkdir -p $out
            cp -R ${./ditdah_e1/src} source
            chmod -R u+w source
            cd source

            JAVA_LIBRARY_PATH="${javaLibraryPath}"
            export COURSIER_CACHE="$NIX_BUILD_TOP/coursier-cache"

            rm -f DitDahE1*.mlirbc

            printf '%s\n' ${pkgs.lib.escapeShellArg (builtins.toJSON releaseConfig)} \
              > "$out/ditdah_e1_config.json"

            scala-cli run \
              --power \
              --offline \
              ${commonScalaArgs} \
              --main-class com.vowstar.ditdah.e1.DitDahE1Module \
              . \
              -- design "$out/ditdah_e1_config.json"

            ${pkgs.circt-install}/bin/firld DitDahE1*.mlirbc \
              --base-circuit DitDahE1 \
              --no-mangle \
              --emit-bytecode \
              -o DitDahE1-linked.mlirbc

            ${pkgs.circt-install}/bin/firtool DitDahE1-linked.mlirbc \
              ${releaseFirtoolArgs} \
              --hgldd-output-dir="$out" \
              -o "$out"

            rm -f "$out"/*_DV.sv \
                  "$out"/layers-*-DV.sv \
                  "$out"/ref_*.sv \
                  "$out"/*_DV.dd \
                  "$out"/*_Formal*.sv \
                  "$out"/layers-*-Formal*.sv \
                  "$out"/*_Formal*.dd
            ${pkgs.gnugrep}/bin/grep -v -E '_DV\.sv|-DV\.sv|_Formal|-Formal' \
              "$out"/filelist.f > "$out"/filelist.f.tmp
            mv "$out"/filelist.f.tmp "$out"/filelist.f
          '';

        releaseProfiles = (builtins.fromJSON (builtins.readFile ./release/profiles.json)).profiles;
        rtlReleasePackages = builtins.listToAttrs (map (profile: {
          name = profile.name;
          value = mkRtlPackage {
            name = profile.name;
            config = profile.config;
          };
        }) releaseProfiles);

        rtlStandard = rtlReleasePackages."fpga-prototype";
        rtlJtag = mkRtlPackage {
          name = "jtag";
          config.enableJtag = true;
        };
        rtlCompressed = mkRtlPackage {
          name = "compressed";
          config.enableC = true;
        };
        rtlFull = rtlReleasePackages.full;
        rtlMinimal = rtlReleasePackages.minimal;
        releaseInputs = pkgs.linkFarm "ditdah-e1-release-inputs" (map (profile: {
          name = profile.name;
          path = rtlReleasePackages.${profile.name};
        }) releaseProfiles);
      in
      {
        packages = {
          default = rtlStandard;
          rtl = rtlStandard;
          rtl-jtag = rtlJtag;
          rtl-minimal = rtlMinimal;
          rtl-sensor-hub = rtlReleasePackages."sensor-hub";
          rtl-power-manager = rtlReleasePackages."power-manager";
          rtl-fpga-prototype = rtlReleasePackages."fpga-prototype";
          rtl-compressed = rtlCompressed;
          rtl-full = rtlFull;
          release-inputs = releaseInputs;
        };

        apps.default = {
          type = "app";
          program = "${buildScript}/bin/build-ditdah-e1";
        };

        apps.build = {
          type = "app";
          program = "${buildScript}/bin/build-ditdah-e1";
        };

        apps.syntheke = {
          type = "app";
          program = "${buildSynthekeScript}/bin/build-ditdah-e1-syntheke";
        };

        apps.score = {
          type = "app";
          program = "${scoreScript}/bin/score-ditdah-e1";
        };

        devShells = {
          smoke = mkRtlShell smokeBuildInputs { };
          full = mkRtlShell fullBuildInputs { SLANG_SO = slangSo; };
          release = pkgs.mkShell {
            buildInputs = releaseBuildInputs;
          };
          ci-evidence = pkgs.mkShell {
            buildInputs = ciEvidenceBuildInputs;
          };
          default = mkRtlShell defaultBuildInputs { SLANG_SO = slangSo; };
        };
      }
    );
}
