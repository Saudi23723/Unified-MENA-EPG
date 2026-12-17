set -e
id relay >/dev/null 2>&1 || useradd -r -s /usr/sbin/nologin relay
mkdir -p /opt/relay && cd /opt/relay
curl -fsSL https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/relay-test/relay/main.go -o main.go
curl -fsSL https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/relay-test/relay/go.mod -o go.mod
export HOME=/root GOCACHE=/root/.cache/go-build GOPATH=/root/go
go build -o /usr/local/bin/saudi-relay .
printf '[Unit]\nDescription=SAUDI.TV relay\nAfter=network-online.target\nWants=network-online.target\n\n[Service]\nUser=relay\nExecStart=/usr/local/bin/saudi-relay\nRestart=always\nRestartSec=2\nLimitNOFILE=65535\nEnvironment=RELAY_LISTEN=:8080\n\n[Install]\nWantedBy=multi-user.target\n' > /etc/systemd/system/saudi-relay.service
systemctl daemon-reload
systemctl enable saudi-relay >/dev/null 2>&1
systemctl restart saudi-relay
sleep 2
systemctl is-active saudi-relay
curl -s http://127.0.0.1:8080/health; echo
curl -s -o /dev/null -w "not-allowed check: %{http_code}\n" http://127.0.0.1:8080/s/00000000/aHR0cHM6Ly9leGFtcGxlLmNvbQ/x
