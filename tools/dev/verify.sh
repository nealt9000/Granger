#!/usr/bin/env bash
# One command that says whether a change is good (Plan TD Phase 1). CI runs `full` on every PR.
#
#   tools/dev/verify.sh fast    # tests of the modules and tools this branch changed (against origin/main), and lint
#   tools/dev/verify.sh full    # every module's unit tests, lint, every tool's tests, generated-file checks
#   tools/dev/verify.sh list    # print what `fast` would run, run nothing
#
# The last line is PASS, or FAIL followed by each failing command: run that command to see why.
# Lint covers the app and the Android modules it uses, not the plain Kotlin ones. Findings listed in
# app/lint-baseline.xml pass; a new one fails.
# Sets JAVA_HOME and ANDROID_HOME itself when they're unset (the Mac Studio's paths, tools/dev/MAC-SETUP.md).
# Python runs in its own venv (VERIFY_VENV, default ~/.venvs/granger-verify), made from
# tools/dev/requirements-verify.txt and remade by itself whenever that file changes.
set -uo pipefail

mode=${1:-fast}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
cd "$ROOT"

if [[ -z "${JAVA_HOME:-}" && -d /opt/homebrew/opt/openjdk@17 ]]; then
  export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
fi
if [[ -z "${ANDROID_HOME:-}" && -d /opt/homebrew/share/android-commandlinetools ]]; then
  export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
fi

# ---- what to run -------------------------------------------------------------------------------------------------

# Gradle modules, as settings.gradle.kts includes them (":core:store" lives in core/store).
modules() {
  grep -o '":[a-z0-9:-]*"' settings.gradle.kts | tr -d '"'
}

# Tools with Python tests: a tests/ folder or test_*.py beside the code.
python_tools() {
  local d
  for d in tools/*/; do
    d=${d%/}
    if [[ -d $d/tests ]] || compgen -G "$d/test_*.py" > /dev/null; then echo "$d"; fi
  done
}

# Files this branch changed: commits since it left origin/main, plus uncommitted and untracked files.
changed_files() {
  local base
  base=$(git merge-base HEAD origin/main 2> /dev/null || git rev-parse HEAD)
  { git diff --name-only "$base"; git ls-files --others --exclude-standard; } | sort -u
}

# Prints one line per step: "gradle <task>…", "py <tool dir>" or "check <command>".
plan_fast() {
  local files f m dir all_gradle=0 gradle=() tools=()
  files=$(changed_files)
  [[ -z $files ]] && return
  while IFS= read -r f; do
    case $f in
      gradle/libs.versions.toml) all_gradle=1; tools+=("tools/upkeep") ;; # its test_vendor.py compares the pins
      build.gradle.kts | settings.gradle.kts | gradle.properties | gradle/*) all_gradle=1 ;;
      catalog/*) gradle+=(":core:catalog:verifyTests" ":core:catalog-api:verifyTests"); tools+=("tools/catalog-gen") ;;
      tools/dev/requirements-verify.txt | tools/dev/verify.sh) tools+=($(python_tools)) ;;
      # tools/upkeep/test_vendor.py compares these.
      tools/vendor.json | core/speech/NOTICE.md | tools/ios/licences/licences.json) tools+=("tools/upkeep") ;;
    esac
    best=""
    for m in $(modules); do
      dir=${m#:}; dir=${dir//://}
      if [[ $f == "$dir/"* && ${#dir} -gt ${#best} ]]; then best=$dir; fi
    done
    [[ -n $best ]] && gradle+=(":${best//\//:}:verifyTests")
    for dir in $(python_tools); do
      [[ $f == "$dir/"* ]] && tools+=("$dir")
    done
  done <<< "$files"
  if ((all_gradle)); then
    echo "gradle verifyTests"
    echo "gradle :app:lintDebug"
  elif ((${#gradle[@]})); then
    echo "gradle $(printf '%s\n' "${gradle[@]}" | sort -u | tr '\n' ' ')"
    echo "gradle :app:lintDebug"
  fi
  ((${#tools[@]})) && printf 'py %s\n' $(printf '%s\n' "${tools[@]}" | sort -u)
  if grep -q '^app/src/main/kotlin/app/granger/theme/GrangerTheme.kt$\|^ios/Granger/Sources/App/Palette.swift$' <<< "$files"; then
    echo "check python3 -I tools/ios/make_palette.py --check"
  fi
  if grep -q '^tools/ios/\|^ios/Granger/Resources/Licences.json$\|Package.resolved$\|^app/src/main/assets/licences.json$\|^gradle/libs.versions.toml$' <<< "$files"; then
    echo "check python3 -I tools/ios/make_licences.py --check"
  fi
}

plan_full() {
  echo "gradle verifyTests"
  echo "gradle :app:lintDebug"
  printf 'py %s\n' $(python_tools)
  echo "check python3 -I tools/ios/make_palette.py --check"
  echo "check python3 -I tools/ios/make_licences.py --check"
}

# ---- running it --------------------------------------------------------------------------------------------------

venv_python() {
  local venv=${VERIFY_VENV:-$HOME/.venvs/granger-verify} req=tools/dev/requirements-verify.txt want have base
  want=$(cat "$req" <(echo torch-cpu-2.16.0) | shasum | cut -c1-12)
  have=$(cat "$venv/.verify-stamp" 2> /dev/null)
  if [[ $want != "$have" ]]; then
    base=$(command -v python3.14 || command -v python3)
    echo "making $venv from $req ($($base --version))" >&2
    rm -rf "$venv"
    "$base" -m venv "$venv" &&
      "$venv/bin/pip" -q install --disable-pip-version-check -r "$req" &&
      "$venv/bin/pip" -q install --disable-pip-version-check torch==2.16.0 --index-url https://download.pytorch.org/whl/cpu &&
      echo "$want" > "$venv/.verify-stamp" || { echo "could not make $venv" >&2; return 1; }
  fi
  echo "$venv/bin/python"
}

failed=()
run() {
  local label=$1; shift
  echo "==> $label"
  if ! "$@"; then failed+=("$label"); fi
}

case $mode in
  fast) steps=$(plan_fast) ;;
  full) steps=$(plan_full) ;;
  list) plan_fast; exit 0 ;;
  *) sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac

if [[ -z $steps ]]; then
  echo "nothing changed against origin/main"
  echo "PASS"
  exit 0
fi

py=""
if grep -q '^py ' <<< "$steps"; then
  py=$(venv_python) || { echo "FAIL: making the verify venv (tools/dev/requirements-verify.txt)"; exit 1; }
fi

while IFS= read -r step; do
  kind=${step%% *}; args=${step#* }
  case $kind in
    gradle) run "./gradlew --continue $args" ./gradlew --continue $args ;;
    py) run "(cd $args && $py -m pytest -q -p no:cacheprovider)" bash -c "cd '$args' && '$py' -m pytest -q -p no:cacheprovider" ;;
    check) run "$args" $args ;;
  esac
done <<< "$steps"

echo
if ((${#failed[@]})); then
  echo "FAIL: $(printf '%s; ' "${failed[@]}" | sed 's/; $//')"
  exit 1
fi
echo "PASS"
