# the relay's recent requests (device, provider host, result) and its state
curl -s https://188-245-9-179.sslip.io/health; echo
journalctl -u saudi-relay --since "${1:-30 min ago}" --no-pager | grep -v "relay on" | tail -n 80
