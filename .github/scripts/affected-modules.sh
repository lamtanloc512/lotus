#!/usr/bin/env bash
# Prints the Maven modules a change can break: the modules whose files changed and every module that depends on them,
# directly or not, as a comma-separated list of module folders. CI builds and tests only these.
#   affected-modules.sh BASE [HEAD]
# Prints "all" when the base is unknown (a new branch, a rewritten history) or a changed file outside the modules can
# change any build (the parent pom, CI itself). Prints nothing when no build reads any changed file: the site, the docs,
# Markdown outside the sources, the licences, the release packaging.
set -euo pipefail

base=${1:-}
head=${2:-HEAD}
if [[ -z $base || $base =~ ^0+$ ]] || ! git cat-file -e "$base^{commit}" 2>/dev/null; then
  echo all
  exit 0
fi

modules=$(sed -n 's|.*<module>\(.*\)</module>.*|\1|p' pom.xml)
is_module() { grep -qx -- "$1" <<<"$modules"; }

declare -A hit=()
while IFS= read -r file; do
  case $file in
    */src/*) ;;
    site/* | docs/* | spike/* | .claude/* | *.md | LICENSE | NOTICE | lotus-pad/packaging/* | lotus-studio/packaging/* | .github/workflows/release.yml) continue ;;
  esac
  top=${file%%/*}
  if [[ $file == */* ]] && is_module "$top"; then
    hit[$top]=1
  else
    echo all
    exit 0
  fi
done < <(git diff --name-only "$base" "$head")

grew=1
while ((grew)); do
  grew=0
  for m in $modules; do
    [[ -n ${hit[$m]:-} ]] && continue
    for dep in $(grep -o '<artifactId>lotus-[a-z0-9-]*</artifactId>' "$m/pom.xml" | sed 's/<[^>]*>//g'); do
      if [[ -n ${hit[$dep]:-} ]]; then
        hit[$m]=1
        grew=1
        break
      fi
    done
  done
done

for m in $modules; do [[ -n ${hit[$m]:-} ]] && echo "$m"; done | paste -sd, -
