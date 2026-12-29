#!/bin/bash
# For the checks: makes this computer trust the certificates that the class server on it makes itself.
root=/var/lib/docker/volumes/shruti-call_caddy/_data/caddy/pki/authorities/local/root.crt
until [ -s $root ]; do sleep 1; done
cp $root /usr/local/share/ca-certificates/class-server.crt
update-ca-certificates
