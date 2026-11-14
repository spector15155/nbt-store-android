#!/bin/sh
# Publish a complete, verified PluginApp directory without restarting HMI.
set -u
LC_ALL=C
export LC_ALL
umask 077
OPERATION='__OPERATION__'
DIGEST='__DIGEST__'
case "$OPERATION" in *[!0-9a-f]*|'') exit 2;; esac
[ "${#OPERATION}" -eq 32 ] || exit 2
case "$DIGEST" in *[!0-9a-f]*|'') exit 2;; esac
[ "${#DIGEST}" -eq 64 ] || exit 2
SRC="/fs/sda0/opt/nbtpm-plugin-$OPERATION"
PUBLISH="$SRC/publish"
PLUGIN='/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager'
AA='/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NbtAad'
LOCK='/fs/sda0/opt/nbtpm-plugin.lock'
JOURNAL="$SRC/install.state"
FILES='libNpmManager.so NpmManager.xml NpmManager_ALL_Texts.zip NpmManager_ALL_Images.zip NpmManager.manifest'
fail() { echo "INSTALL-FAILED: $*" >&2; exit 1; }
safe_dir() { [ -d "$1" ] && [ ! -L "$1" ]; }
safe_file() { [ -f "$1" ] && [ ! -L "$1" ]; }
absent() { [ ! -e "$1" ] && [ ! -L "$1" ]; }
lines() { for line do echo "$line" || return 1; done; }
[ "$(uname -s)" = QNX ] || fail 'QNX required'
case "$(uname -n)" in hu-omap|hu-omap.*) ;; *) fail 'hu-omap required';; esac
credentials=$(pidin -p "$$" -F '%a %W') || fail 'cannot verify root'
root_ok=0
while read -r p u extra; do
    [ "$p" = "$$" ] || continue
    [ "$u" = 0 ] && [ -z "$extra" ] || fail 'root required'
    root_ok=1
done <<CREDENTIALS
$credentials
CREDENTIALS
[ "$root_ok" -eq 1 ] || fail 'root not verified'
for p in "$SRC" /fs /fs/sda0 /fs/sda0/opt /fs/sda0/opt/hmi /fs/sda0/opt/hmi/ID5 /fs/sda0/opt/hmi/ID5/data /fs/sda0/opt/hmi/ID5/data/ro /fs/sda0/opt/hmi/ID5/data/ro/Plugins "$AA"; do
    safe_dir "$p" || fail "unsafe directory: $p"
done
absent "$PLUGIN" || fail 'plugin directory already exists; no overwrite'
absent "$PUBLISH" && absent "$LOCK" && absent "$JOURNAL" || fail 'existing plugin transaction requires inspection'
safe_file "$AA/libNbtAad.so" || fail 'Android Auto plugin is not a regular file'
for p in /var/opt/nbtpm/volume-uncertain /fs/sda0/opt/nbtpm/pending /var/opt/nbtpm-bootstrap.lock; do
    absent "$p" || fail "unresolved state: $p"
done
for f in $FILES; do safe_file "$SRC/$f" && [ -s "$SRC/$f" ] || fail "missing upload: $f"; done
lock_owned=0
publish_intended=0
finished=0
cleanup() {
    result=$?
    trap - 0 1 2 15
    rollback_ok=1
    if [ "$result" -ne 0 ] && [ "$publish_intended" -eq 1 ] && { [ -e "$PLUGIN" ] || [ -L "$PLUGIN" ]; }; then
        owned=1
        safe_dir "$PLUGIN" && absent "$PUBLISH" || owned=0
        for f in $FILES; do safe_file "$PLUGIN/$f" && diff "$SRC/$f" "$PLUGIN/$f" >/dev/null 2>&1 || owned=0; done
        if [ "$owned" -eq 1 ] && absent "$SRC/quarantine"; then mv "$PLUGIN" "$SRC/quarantine" || rollback_ok=0; else rollback_ok=0; fi
    fi
    readonly_ack=0
    if mount -o remount ro /fs/sda0 || mount -o remount,ro /fs/sda0; then readonly_ack=1
    else result=1; echo 'INSTALL-FAILED: read-only restoration unconfirmed; lock retained' >&2; fi
    if [ "$rollback_ok" -ne 1 ]; then result=1; echo 'INSTALL-FAILED: rollback unconfirmed; lock retained' >&2; fi
    if [ "$lock_owned" -eq 1 ]; then
        phase=failed
        [ "$result" -ne 0 ] || phase=installed
        [ "$readonly_ack" -eq 1 ] || phase=readonly-unconfirmed
        [ "$rollback_ok" -eq 1 ] || phase=rollback-unconfirmed
        lines NBTPM-PLUGIN-INSTALL-1 "operation=$OPERATION" "digest=$DIGEST" "phase=$phase" "hmi_restart=not_requested" > "$JOURNAL" || result=1
        if [ "$readonly_ack" -eq 1 ] && [ "$rollback_ok" -eq 1 ]; then
            destination="$SRC/lock-failed"
            [ "$result" -ne 0 ] || destination="$SRC/lock-done"
            if safe_file "$LOCK/owner" && [ "$(cat "$LOCK/owner")" = "$OPERATION" ] && absent "$destination"; then mv "$LOCK" "$destination" || result=1
            else result=1; echo 'INSTALL-FAILED: operation lock ownership unconfirmed' >&2; fi
        fi
    fi
    if [ "$result" -eq 0 ] && [ "$finished" -eq 1 ]; then echo "PLUGIN_INSTALLED=$OPERATION"; fi
    exit "$result"
}
trap cleanup 0
trap 'exit 1' 1 2 15
mount -o remount rw /fs/sda0 || true
mount -o remount,rw /fs/sda0 || true
echo ok > "$SRC/.write-test" || fail 'application volume is still read-only'
[ "$(cat "$SRC/.write-test")" = ok ] || fail 'write test mismatch'
rm "$SRC/.write-test" || fail 'cannot remove own write test'
mkdir "$LOCK" || fail 'plugin operation is already running'
lock_owned=1
echo "$OPERATION" > "$LOCK/owner" || fail 'cannot record lock ownership'
lines NBTPM-PLUGIN-INSTALL-1 "operation=$OPERATION" "digest=$DIGEST" phase=copying > "$JOURNAL" || fail 'cannot record operation'
mkdir "$PUBLISH" || fail 'cannot create private publish directory'
for f in $FILES; do
    cp "$SRC/$f" "$PUBLISH/$f" || fail "copy failed: $f"
    diff "$SRC/$f" "$PUBLISH/$f" >/dev/null || fail "copy verification failed: $f"
done
chmod 755 "$PUBLISH/libNpmManager.so" || fail 'cannot set library permissions'
chmod 644 "$PUBLISH/NpmManager.manifest" "$PUBLISH/NpmManager.xml" "$PUBLISH/NpmManager_ALL_Texts.zip" "$PUBLISH/NpmManager_ALL_Images.zip" || fail 'cannot set resource permissions'
chmod 755 "$PUBLISH" || fail 'cannot set plugin directory permissions'
safe_file "$AA/libNbtAad.so" || fail 'Android Auto plugin is no longer a regular file'
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync verified plugin files'; fi
absent "$PLUGIN" || fail 'plugin destination appeared; no overwrite'
lines NBTPM-PLUGIN-INSTALL-1 "operation=$OPERATION" "digest=$DIGEST" phase=publishing > "$JOURNAL" || fail 'cannot record publication'
publish_intended=1
mv "$PUBLISH" "$PLUGIN" || fail 'cannot publish complete plugin directory'
for f in $FILES; do safe_file "$PLUGIN/$f" && diff "$SRC/$f" "$PLUGIN/$f" >/dev/null || fail "published verification failed: $f"; done
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync plugin publication'; fi
finished=1
exit 0
