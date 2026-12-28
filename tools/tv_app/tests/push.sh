# commit what is staged, run the gate, push
cd /tmp/m2 && printf '%s\n\nCo-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>\nClaude-Session: https://claude.ai/code/session_01AacJYm2pcVF6tgMRfUBszt\n' "$1" > /tmp/msx/msg.txt
git -c user.name=Claude -c user.email=noreply@anthropic.com commit -q -F /tmp/msx/msg.txt || exit 1
git worktree prune; rm -rf /tmp/gate; git worktree add -q --detach /tmp/gate HEAD
g=$(cd /tmp/gate && timeout 280 python3 tools/whole_build_gate.py 2>&1 | tail -1 | cut -c1-200); echo "$g"; git worktree remove --force /tmp/gate
case "$g" in "no gate fails about the whole build"*) ;; *) echo "NOT PUSHED"; exit 1;; esac
for i in 1 2 3 4 5; do git fetch -q origin main && git -c user.name=Claude -c user.email=noreply@anthropic.com rebase -q FETCH_HEAD && git push -q origin HEAD:main && echo pushed && break; sleep 3; done
git log -1 --format='%h %s' | cat
