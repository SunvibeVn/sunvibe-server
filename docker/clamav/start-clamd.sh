#!/bin/sh
# Starts clamd and, when the signatures changed while it loaded them, has it load them once more.
# clamd opens its sockets and records the state of the signatures folder only after that first load. What freshclam
# writes meanwhile is lost: nobody can tell clamd, and its SelfCheck compares with the changed folder and says "Database
# status OK". A RELOAD records the state before it loads, so after it SelfCheck finds every later change by itself.
# ./gradlew :app:realClamdTest proves this with the pinned image: run it when the image changes.
config=/etc/clamav-sunvibe/clamd.conf

state() {
	ls -ln --full-time /var/lib/clamav
}

before=$(state)
(
	until clamdscan --config-file="$config" --ping 1 >/dev/null 2>&1; do
		sleep 2
	done
	if [ "$(state)" != "$before" ]; then
		echo "start-clamd: the signatures changed while clamd loaded them, it loads them again"
		until clamdscan --config-file="$config" --reload; do
			sleep 2
		done
	fi
) &
# clamd is process 1, so it gets the stop signal, and the container ends when it ends
exec clamd --foreground --config-file="$config"
