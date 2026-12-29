#!/bin/bash
# For the checks: the firewall that Ubuntu has on Oracle Cloud. It's loaded at every start and only lets SSH in.
DEBIAN_FRONTEND=noninteractive apt-get install -y -q iptables-persistent ||
	{ apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get install -y -q iptables-persistent; }
cat >/etc/iptables/rules.v4 <<'END'
*filter
:INPUT ACCEPT [0:0]
:FORWARD ACCEPT [0:0]
:OUTPUT ACCEPT [463:49013]
:InstanceServices - [0:0]
-A INPUT -m state --state RELATED,ESTABLISHED -j ACCEPT
-A INPUT -p icmp -j ACCEPT
-A INPUT -i lo -j ACCEPT
-A INPUT -p udp --sport 123 -j ACCEPT
-A INPUT -p tcp -m state --state NEW -m tcp --dport 22 -j ACCEPT
-A INPUT -j REJECT --reject-with icmp-host-prohibited
-A FORWARD -j REJECT --reject-with icmp-host-prohibited
COMMIT
END
netfilter-persistent reload
