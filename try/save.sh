#!/bin/bash
git config user.name 'github-actions[bot]'; git config user.email '41898282+github-actions[bot]@users.noreply.github.com'
git add -f "$@" && git commit -q -m "Results: $*"
for i in 1 2 3 4 5; do git pull -q --rebase && git push -q && break; sleep 3; done
