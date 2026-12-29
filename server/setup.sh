#!/bin/bash
# Turns a fresh Ubuntu server into a class server for Shruti Call. It's safe to run again.
#
#   sudo ./setup.sh <Google web client ID> <your Google address> [<server name>]
#
# Without a server name it takes one that works straight away, such as 203-0-113-5.sslip.io for 203.0.113.5.
# A name of your own has to point to this server first, and so does the same name with "turn." in front.
set -euo pipefail
cd "$(dirname "$0")"

say() { echo "==> $*"; }
fail() { echo "Stopped: $*" >&2; exit 1; }
saved() { sed -n "s/^$1=//p" .env 2>/dev/null || true; }

client_id=${1:-$(saved GOOGLE_CLIENT_ID)}
owner=${2:-$(saved OWNER)}
host=${3:-$(saved HOST)}
[ "$(id -u)" = 0 ] || fail "please start this with sudo."
[[ $client_id =~ ^[0-9]+-[a-z0-9]+\.apps\.googleusercontent\.com$ ]] ||
	fail "\"$client_id\" isn't a Google client ID. It looks like 123-abc.apps.googleusercontent.com."
[[ $owner =~ ^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$ ]] || fail "\"$owner\" isn't an email address."

# What Oracle calls a public address isn't on the server itself, and is attached a moment after it starts.
public_ip() {
	for _ in $(seq 60); do
		for site in https://checkip.amazonaws.com https://api.ipify.org https://ipv4.icanhazip.com; do
			ip=$(curl -4fsS -m 5 "$site" 2>/dev/null | tr -d '[:space:]') || continue
			[[ $ip =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]] && echo "$ip" && return
		done
		sleep 5
	done
	fail "this server can't reach the internet."
}

say "Finding this server's address"
public_ip=${PUBLIC_IP:-$(public_ip)}
private_ip=$(ip -4 route get 1.1.1.1 | sed -n 's/.* src \([0-9.]*\).*/\1/p')
host=${host:-${public_ip//./-}.sslip.io}

say "Opening the ports that calls use"
tcp=80,443,7881 udp=443,7882
iptables -C INPUT -p tcp -m multiport --dports $tcp -j ACCEPT 2>/dev/null || {
	iptables -I INPUT -p tcp -m multiport --dports $tcp -j ACCEPT
	iptables -I INPUT -p udp -m multiport --dports $udp -j ACCEPT
}
rules=/etc/iptables/rules.v4 # Oracle's Ubuntu loads these at every start, and they close everything but SSH
if [ -f $rules ] && ! grep -q "dports $tcp" $rules; then
	sed -i "0,/^-A INPUT/s//-A INPUT -p tcp -m multiport --dports $tcp -j ACCEPT\n-A INPUT -p udp -m multiport --dports $udp -j ACCEPT\n&/" $rules
fi
if command -v ufw >/dev/null && [[ $(ufw status) == *"Status: active"* ]]; then
	ufw allow $tcp/tcp && ufw allow $udp/udp
fi

if [ "$(awk '/^MemTotal/ {print $2}' /proc/meminfo)" -lt 1500000 ] && [ -z "$(swapon --show)" ]; then
	say "Adding swap space, because this server has little memory"
	fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile
	echo "/swapfile none swap sw 0 0" >>/etc/fstab
fi

if ! docker compose version >/dev/null 2>&1; then
	say "Installing Docker"
	export DEBIAN_FRONTEND=noninteractive
	apt-get -o DPkg::Lock::Timeout=600 update -q
	apt-get -o DPkg::Lock::Timeout=600 install -y -q docker.io docker-buildx docker-compose-v2
fi

secret=$(saved LIVEKIT_API_SECRET)
(
	umask 077
	cat >.env <<-END
		HOST=$host
		PUBLIC_IP=$public_ip
		PRIVATE_IP=$private_ip
		OWNER=$owner
		GOOGLE_CLIENT_ID=$client_id
		LIVEKIT_API_KEY=class-server
		LIVEKIT_API_SECRET=${secret:-$(openssl rand -hex 32)}
	END
)

say "Starting the class server"
# Not left to Docker Compose, because its newer versions refuse to build with the server's own network. Oracle's
# firewall can get in the way of any other.
docker build -q --network host -t shruti-call-passes passes
docker compose up -d --remove-orphans --quiet-pull

say "Waiting for its certificate"
for _ in $(seq 60); do
	if curl -fsS -m 5 -o /dev/null --resolve "$host:443:127.0.0.1" "https://$host/about" 2>/dev/null; then
		say "Ready. In Shruti Call, use this address as your class server: $host"
		exit
	fi
	sleep 5
done
docker compose logs --no-log-prefix --tail 20 caddy >&2
fail "https://$host doesn't work yet. The lines above say why. Are ports 80 and 443 open to everyone?"
