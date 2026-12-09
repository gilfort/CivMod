#!/usr/bin/env bash
# Runs Gradle and prints only what matters: compile errors, this project's compiler warnings,
# the Gradle failure block, and for runData the generated files that changed.
# The full log stays in build/gradle-<first task>.log; read it only for lines this summary points to.
#
# Usage: scripts/gradle-quiet.sh <task> [more tasks or gradle args]
#   scripts/gradle-quiet.sh build
#   scripts/gradle-quiet.sh runData          # adds -PnoDevMods itself, as CLAUDE.md asks
#   scripts/gradle-quiet.sh compileJava --offline
# Exit code: Gradle's.
#
# Warnings come from the compile step. When Gradle skips it (UP-TO-DATE or build cache) it prints
# none, and the summary says so. Run with `clean compileJava` to list every warning again.
set -u
cd "$(dirname "$0")/.."

if [ $# -eq 0 ]; then
    echo "usage: scripts/gradle-quiet.sh <task> [gradle args]" >&2
    exit 2
fi

task=$1
log="build/gradle-${task//[^A-Za-z0-9_-]/_}.log"
mkdir -p build

extra=()
case " $* " in
    *" runData "*) case " $* " in *" -PnoDevMods "*) ;; *) extra+=(-PnoDevMods) ;; esac ;;
esac

./gradlew "$@" ${extra[@]+"${extra[@]}"} --console=plain > "$log" 2>&1
code=$?

# Compile errors (javac / Error Prone) with two lines of context.
grep -E "\.java:[0-9]+: error:" -A2 "$log" | head -60

# Warnings in this project's sources. Dependency class-file noise ([classfile], .gradle caches) is dropped.
# Full detail only for files this branch changed (vs origin/main, uncommitted and new files included);
# warnings in untouched files are summed up per check, they are not part of the story.
warnings=$(grep -E "[\\/]src[\\/].*\.java:[0-9]+: warning:" "$log" | sed -E 's#^.*[\\/]src[\\/]#src/#; s#\\#/#g' | sort -u)
if [ -n "$warnings" ]; then
    touched=$( { git diff --name-only origin/main 2>/dev/null; git ls-files --others --exclude-standard; } | sort -u | sed 's#$#:#')
    mine=$(echo "$warnings" | grep -F -f <(echo "$touched") || true)
    others=$(echo "$warnings" | grep -vF -f <(echo "$touched") || true)
    if [ -n "$mine" ]; then
        echo "Warnings in files you changed ($(echo "$mine" | wc -l)), fix them:"
        echo "$mine" | head -30 | sed 's/^/  /'
        [ "$(echo "$mine" | wc -l)" -gt 30 ] && echo "  ... more in $log"
    else
        echo "Warnings in files you changed: none"
    fi
    if [ -n "$others" ]; then
        echo "Warnings in untouched files: $(echo "$others" | wc -l) ($(echo "$others" | grep -oE 'warning: \[[A-Za-z]+\]' | sed 's/warning: //' | sort | uniq -c | sort -rn | head -4 | awk '{printf "%s x%s, ", $2, $1}' | sed 's/, $//'))"
    fi
elif grep -qE "^> Task :compile(Gametest)?Java$" "$log"; then
    echo "Warnings in project sources: none"
elif grep -qE "^> Task :compile(Gametest)?Java " "$log"; then
    echo "Warnings: compile step was skipped (UP-TO-DATE or cached), so none were printed"
fi

# Gradle failure block and failed tasks.
grep -E "^\* What went wrong:" -A6 "$log" | head -20
grep -E "^> Task .* FAILED" "$log" | head -10

# runData: what the generator changed (the generated files are committed with the story).
case " $* " in
    *" runData "*)
        if [ $code -eq 0 ]; then
            changed=$(git status --short -- src/generated)
            if [ -n "$changed" ]; then
                echo "runData changed $(echo "$changed" | wc -l) file(s) in src/generated:"
                echo "$changed" | head -20 | sed 's/^/  /'
                [ "$(echo "$changed" | wc -l)" -gt 20 ] && echo "  ... more: git status --short -- src/generated"
            else
                echo "runData: src/generated unchanged"
            fi
        fi
        ;;
esac

# Safety net: a failure none of the filters recognised still shows its end.
if [ $code -ne 0 ] && ! grep -qE "\.java:[0-9]+: error:|^\* What went wrong:|^> Task .* FAILED" "$log"; then
    echo "Unrecognised failure, last 30 log lines:"
    tail -30 "$log"
fi

grep -E "^BUILD (SUCCESSFUL|FAILED)" "$log"
echo "EXIT=$code (full log: $log)"
exit $code
