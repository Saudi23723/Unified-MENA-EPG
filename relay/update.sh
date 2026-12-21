# rebuild the relay from a given commit (arg 1) and show its state; then the last log lines
set -e
cd /opt/relay
curl -fsSL "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/$1/relay/main.go" -o main.go
HOME=/root GOCACHE=/root/.cache/go-build GOPATH=/root/go go build -o /usr/local/bin/saudi-relay .
systemctl restart saudi-relay
sleep 2
systemctl is-active saudi-relay
curl -s https://188-245-9-179.sslip.io/health; echo
