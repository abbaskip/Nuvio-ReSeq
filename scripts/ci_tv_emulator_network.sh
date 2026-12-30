#!/usr/bin/env bash
# Private to an ephemeral GitHub-hosted runner. Android TV's retail image has no root.
set -euo pipefail
group=reseq_tv_emulator
case "$1" in
  prepare)
    if ! ldconfig -p | grep -F 'libpulse.so.0 ' >/dev/null; then
      sudo apt-get update -qq
      sudo apt-get install -y --no-install-recommends libpulse0
    fi
    "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install emulator --channel=0 >/dev/null
    sudo groupadd --system "$group"
    group_id=$(getent group "$group" | cut -d: -f3)
    for firewall in iptables ip6tables; do
      sudo "$firewall" -I OUTPUT 1 -m owner --gid-owner "$group_id" ! -o lo -j REJECT
      for protocol in tcp udp; do
        sudo "$firewall" -I OUTPUT 1 -m owner --gid-owner "$group_id" -p "$protocol" --dport 53 -j REJECT
      done
    done
    executable="$ANDROID_HOME/emulator/emulator"
    test -x "$executable" && test ! -e "$executable.reseq-original"
    sudo mv "$executable" "$executable.reseq-original"
    sudo tee "$executable" >/dev/null <<'WRAPPER'
#!/usr/bin/env bash
exec sudo /usr/bin/setpriv --reuid="$(id -u)" --regid="$(getent group reseq_tv_emulator | cut -d: -f3)" --init-groups \
  /usr/bin/env HOME="$HOME" USER="$(id -un)" ANDROID_HOME="$ANDROID_HOME" ANDROID_SDK_ROOT="$ANDROID_HOME" \
  ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}" "$0.reseq-original" "$@"
WRAPPER
    sudo chmod 755 "$executable"
    "$executable" -version
    ;;
  verify)
    group_id=$(getent group "$group" | cut -d: -f3)
    test -n "$group_id"
    for firewall in iptables ip6tables; do
      sudo "$firewall" -C OUTPUT -m owner --gid-owner "$group_id" ! -o lo -j REJECT
      for protocol in tcp udp; do
        sudo "$firewall" -C OUTPUT -m owner --gid-owner "$group_id" -p "$protocol" --dport 53 -j REJECT
      done
    done
    found=0
    for process in /proc/[0-9]*; do
      exe=$(readlink "$process/exe" 2>/dev/null) || continue
      case "${exe##*/}" in qemu-system-*) ;; *) continue ;; esac
      # xt_owner uses the socket's filesystem group. Check every QEMU thread.
      checked=0
      for thread in "$process"/task/[0-9]*; do
        status="$thread/status"
        if ! fs_gid=$(awk '$1=="Gid:" {print $5}' "$status" 2>/dev/null); then
          # A worker may exit between the directory listing and the read.
          # An unreadable live worker still fails verification.
          test ! -d "$thread" || exit 1
          continue
        fi
        test "$fs_gid" = "$group_id"
        checked=$((checked + 1))
      done
      test "$checked" -gt 0
      found=$((found + 1))
    done
    test "$found" -ge 1
    echo "Confirmed QEMU egress filtering for $found emulator process(es)."
    ;;
  *) exit 2 ;;
esac
