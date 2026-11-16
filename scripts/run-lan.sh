#!/bin/sh
set -eu
cd "$(dirname "$0")/.."

# The current Wi-Fi address can change when the Mac joins a different network.
address=${CAMPUS_CLUB_LAN_IP:-}
if [ -z "$address" ]; then
    case "$(uname -s)" in
        Darwin)
            device=$(route -n get default 2>/dev/null | awk '/interface:/ { print $2; exit }')
            if [ -n "$device" ]; then address=$(ipconfig getifaddr "$device" 2>/dev/null || true); fi
            if [ -z "$address" ]; then address=$(ipconfig getifaddr en0 2>/dev/null || true); fi
            ;;
        Linux)
            address=$(ip -4 route get 192.0.2.1 2>/dev/null | awk '{for (i=1;i<NF;i++) if ($i=="src") {print $(i+1);exit}}')
            ;;
    esac
fi
if ! printf '%s\n' "$address" | awk -F. 'NF!=4 {exit 1} {for(i=1;i<=4;i++) if($i !~ /^[0-9]+$/ || $i>255) exit 1; if ($1==127 || $1==0) exit 1}'; then
    printf '%s\n' 'Set CAMPUS_CLUB_LAN_IP to this computer’s Wi-Fi IPv4 address, then run this script again.' >&2
    exit 1
fi
# Reuse the installed application so a LAN demonstration needs no build service.
distribution=build/install/CampusClubApp
set -- "$distribution"/lib/CampusClubApp-*.jar
archive=$1
if [ ! -x "$distribution/bin/CampusClubApp" ] || [ ! -f "$archive" ] ||
   [ -n "$(find src/main gradle build.gradle.kts settings.gradle.kts -newer "$archive" -print | head -n 1)" ]; then
    ./gradlew --console=plain installDist
fi

export CAMPUS_CLUB_HOST=0.0.0.0
export CAMPUS_CLUB_ALLOWED_ORIGINS="http://$address:8080"
printf 'Phone on the same Wi-Fi: %s\nMac administrator: %s\n' "$CAMPUS_CLUB_ALLOWED_ORIGINS/" 'http://127.0.0.1:8081/admin/'
exec "$distribution/bin/CampusClubApp"
