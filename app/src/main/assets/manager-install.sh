#!/bin/sh
# Static initial-install transaction. The Android controller substitutes the two IDs.
set -u
LC_ALL=C
export LC_ALL
umask 077

OPERATION='__OPERATION__'
DIGEST='__DIGEST__'
case "$OPERATION" in *[!0-9a-f]*|'') echo 'Invalid operation ID' >&2; exit 2;; esac
[ "${#OPERATION}" -eq 32 ] || { echo 'Invalid operation ID' >&2; exit 2; }
case "$DIGEST" in *[!0-9a-f]*|'') echo 'Invalid bundle digest' >&2; exit 2;; esac
[ "${#DIGEST}" -eq 64 ] || { echo 'Invalid bundle digest' >&2; exit 2; }

SRC="/fs/sda0/opt/nbtpm-setup-$OPERATION"
HELPER='/fs/sda0/opt/nbtpm'
PLUGIN='/fs/sda0/opt/hmi/ID5/data/ro/Plugins/NpmManager'
TXBASE='/fs/sda0/opt/nbtpm-bootstrap'
TX="$TXBASE/$OPERATION"
STATE='/var/opt/nbtpm'
LOCK='/var/opt/nbtpm-bootstrap.lock'
JOURNAL="/var/opt/nbtpm-bootstrap-$OPERATION.state"
UNCERTAIN="$STATE/volume-uncertain"
PROFILE="$STATE/device.conf"
PROFILE_TMP="$STATE/device-$OPERATION.tmp"
OWN_HELPER="$TX/helper-publish-intent"
OWN_PLUGIN="$TX/plugin-publish-intent"

lines() { for line do echo "$line" || return 1; done; }
fail() { echo "INSTALL-FAILED: $*" >&2; exit 1; }
safe_dir() { [ -d "$1" ] && [ ! -L "$1" ]; }
safe_file() { [ -f "$1" ] && [ ! -L "$1" ]; }
absent() { [ ! -e "$1" ] && [ ! -L "$1" ]; }

[ "$(uname -s)" = QNX ] || fail 'QNX required'
case "$(uname -n)" in hu-omap|hu-omap.*) ;; *) fail 'hu-omap required';; esac
credentials=$(pidin -p "$$" -F '%a %W') || fail 'cannot verify process credentials'
root_ok=0
while read -r p u extra; do
    [ "$p" = "$$" ] || continue
    [ "$u" = 0 ] && [ -z "$extra" ] || fail 'root privilege required'
    root_ok=1
done <<CREDENTIALS
$credentials
CREDENTIALS
[ "$root_ok" -eq 1 ] || fail 'root privilege not verified'

# Final paths must be real directories. /var on this HU is the symlink /var -> /fs/sda1.
var_ok=0
if [ -d /var ] && [ ! -L /var ]; then var_ok=1
elif [ -L /var ] && [ -d /var ]; then
    var_link=$(ls -ld /var) || fail 'cannot inspect /var'
    case "$var_link" in
        *'-> /fs/sda1') var_ok=1 ;;
    esac
fi
[ "$var_ok" -eq 1 ] || fail 'unsafe or missing directory: /var'
for p in "$SRC" /fs /fs/sda0 /fs/sda0/opt /fs/sda0/opt/hmi /fs/sda0/opt/hmi/ID5 /fs/sda0/opt/hmi/ID5/data /fs/sda0/opt/hmi/ID5/data/ro /fs/sda0/opt/hmi/ID5/data/ro/Plugins /var/opt; do
    safe_dir "$p" || fail "unsafe or missing directory: $p"
done
for p in "$HELPER" "$PLUGIN"; do absent "$p" || fail "initial install refuses existing final path: $p"; done
safe_dir "$STATE" || { absent "$STATE" || fail 'unsafe state directory'; mkdir "$STATE" || fail 'cannot create state directory'; safe_dir "$STATE" || fail 'unsafe state directory'; }
for p in "$TXBASE" "$TX" "$LOCK" "$JOURNAL" "$UNCERTAIN" "$PROFILE" "$PROFILE_TMP" /fs/sda0/opt/nbtpm/pending "$STATE/hmi-disabled" "$STATE/hmi-attempt" "$STATE/hmi-arm" "$STATE/boot-trial" "$STATE/boot-attempt" "/var/opt/nbtpm-bootstrap-$OPERATION.lock-done" "/var/opt/nbtpm-bootstrap-$OPERATION.lock-failed"; do
    absent "$p" || fail "existing recovery state blocks installation: $p"
done
[ ! -e "$LOCK" ] && [ ! -L "$LOCK" ] || fail 'bootstrap lock already exists; inspect stale operation'

for f in bootstrap.npm nbtpm-inspect nbtpm nbtpm-boot-guard libNpmManager.so NpmManager.manifest NpmManager.xml NpmManager_ALL_Texts.zip NpmManager_ALL_Images.zip; do
    safe_file "$SRC/$f" && [ -s "$SRC/$f" ] || fail "missing or unsafe upload: $f"
done
chmod 700 "$SRC/nbtpm-inspect" || fail 'cannot execute staged diagnostic from RAM'
ram_capabilities=$("$SRC/nbtpm-inspect" capabilities) || fail 'uploaded kit lacks executable diagnostic capabilities'
[ "$ram_capabilities" = 'NBTPM-INSPECT-2 fingerprint readonly' ] || fail 'uploaded kit lacks required read-only diagnostics'

mkdir "$LOCK" || fail 'bootstrap lock already exists; inspect stale operation'
lock_owned=1
lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=locked" > "$JOURNAL" || fail 'cannot persist journal'
lines "operation=$OPERATION" "journal=$JOURNAL" > "$LOCK/owner" || fail 'cannot persist lock owner'
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync transaction journal'; fi

[ ! -e "$STATE/pending" ] && [ ! -L "$STATE/pending" ] || fail 'pending state blocks installation'
[ ! -e "$STATE/volume-uncertain" ] && [ ! -L "$STATE/volume-uncertain" ] || fail 'uncertain volume blocks installation'

rw_attempted=0
rw=0
readonly_verified=0
published_helper=0
published_plugin=0
profile_created=0
rollback_ok=1
finished=0
cleanup() {
    result=$?
    trap - 0 1 2 15
    if [ "$result" -ne 0 ]; then
        if [ "$rw" -eq 1 ]; then
            if [ -e "$PLUGIN" ] || [ -L "$PLUGIN" ]; then
                owned=$(cat "$PLUGIN/.nbtpm-operation" 2>/dev/null || true)
                owned_ok=1
                safe_dir "$PLUGIN" || owned_ok=0
                [ "$owned" = "operation=$OPERATION plugin" ] || owned_ok=0
                for f in libNpmManager.so NpmManager.manifest NpmManager.xml NpmManager_ALL_Texts.zip NpmManager_ALL_Images.zip; do diff "$SRC/$f" "$PLUGIN/$f" >/dev/null 2>&1 || owned_ok=0; done
                if [ "$owned_ok" -eq 1 ] && absent "$TX/quarantine-plugin"; then mv "$PLUGIN" "$TX/quarantine-plugin" || rollback_ok=0; else rollback_ok=0; fi
            fi
            if [ -e "$HELPER" ] || [ -L "$HELPER" ]; then
                owned=$(cat "$HELPER/.nbtpm-operation" 2>/dev/null || true)
                owned_ok=1
                safe_dir "$HELPER" || owned_ok=0
                [ "$owned" = "operation=$OPERATION helper" ] || owned_ok=0
                for f in bootstrap.npm nbtpm-inspect nbtpm nbtpm-boot-guard; do diff "$SRC/$f" "$HELPER/$f" >/dev/null 2>&1 || owned_ok=0; done
                if [ "$owned_ok" -eq 1 ] && absent "$TX/quarantine-helper"; then mv "$HELPER" "$TX/quarantine-helper" || rollback_ok=0; else rollback_ok=0; fi
            fi
            if [ "$profile_created" -eq 1 ] && { [ -e "$PROFILE" ] || [ -L "$PROFILE" ]; }; then
                expected="NBTPM-DEVICE-1 $fingerprint deny-local-packages"
                actual=''
                if safe_file "$PROFILE"; then actual=$(cat "$PROFILE" 2>/dev/null || true); fi
                if [ "$actual" = "$expected" ]; then rm "$PROFILE" || rollback_ok=0; else rollback_ok=0; fi
            fi
            if [ "$rollback_ok" -eq 1 ]; then
                lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=rolled-back" > "$JOURNAL" || rollback_ok=0
            else
                lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=rollback-incomplete" >> "$JOURNAL" 2>/dev/null || :
            fi
        fi
    fi
    if [ "$rw_attempted" -eq 1 ]; then
        mount -o remount ro /fs/sda1 || true
        if mount -o remount ro /fs/sda0; then
            rw=0
            readonly_verified=1
            if [ "$result" -eq 0 ] && [ "$finished" -eq 1 ] && [ "$readonly_verified" -eq 1 ]; then
                rm "$UNCERTAIN" || result=1
            elif [ "$result" -ne 0 ] && [ "$rollback_ok" -eq 1 ] && [ "$readonly_verified" -eq 1 ]; then
                rm "$UNCERTAIN" || rollback_ok=0
            fi
        else
            result=1
            echo 'INSTALL-FAILED: could not confirm read-only remount; uncertainty marker retained' >&2
            if [ -e "$JOURNAL" ]; then lines 'phase=readonly-remount-failed' >> "$JOURNAL" 2>/dev/null || :; fi
        fi
    fi
    if [ "$result" -eq 0 ] && [ "$finished" -eq 1 ]; then
        lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "status=installed" "hmi_startup=blocked" > "$JOURNAL" || result=1
        if [ "$result" -eq 0 ]; then absent "/var/opt/nbtpm-bootstrap-$OPERATION.lock-done" && mv "$LOCK" "/var/opt/nbtpm-bootstrap-$OPERATION.lock-done" || result=1; fi
        if [ "$result" -eq 0 ]; then echo "INSTALLED_STARTUP_BLOCKED=$OPERATION"; fi
    elif [ "$rw_attempted" -eq 1 ] && [ "$rollback_ok" -eq 1 ] && [ "$rw" -eq 0 ] && [ "$readonly_verified" -eq 1 ]; then
        absent "/var/opt/nbtpm-bootstrap-$OPERATION.lock-failed" && mv "$LOCK" "/var/opt/nbtpm-bootstrap-$OPERATION.lock-failed" 2>/dev/null || :
    fi
    exit "$result"
}
trap cleanup 0
trap 'exit 1' 1 2 15

lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=prepared" > "$JOURNAL" || fail 'cannot update journal'
[ -e "$UNCERTAIN" ] || [ -L "$UNCERTAIN" ] && fail 'uncertain volume marker already exists'
lines "operation=$OPERATION" "journal=$JOURNAL" > "$UNCERTAIN" || fail 'cannot persist uncertainty marker'
rw_attempted=1
# Same sequence as nbt-aa-installer: try the remount forms, then prove the write
# with a test file. The mount command's exit code is not the proof.
mount -o remount rw /fs/sda0 || true
mount -o remount,rw /fs/sda0 || true
mount -o remount rw /fs/sda1 || true
mount -o remount,rw /fs/sda1 || true
mount -o remount rw / || true
mount -o remount,rw / || true
rm -f /fs/sda0/opt/.nbtaa_wtest /var/opt/.nbtaa_wtest
echo ok > /fs/sda0/opt/.nbtaa_wtest || fail 'application volume is still read-only after remount'
echo ok > /var/opt/.nbtaa_wtest || fail 'settings volume /var/opt is still read-only after remount'
wtest=$(cat /fs/sda0/opt/.nbtaa_wtest 2>/dev/null || true)
vtest=$(cat /var/opt/.nbtaa_wtest 2>/dev/null || true)
rm -f /fs/sda0/opt/.nbtaa_wtest /var/opt/.nbtaa_wtest
[ "$wtest" = ok ] || fail 'application volume is still read-only after remount'
[ "$vtest" = ok ] || fail 'settings volume /var/opt is still read-only after remount'
rw=1
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync read-write app volume'; fi

# Recheck final and transaction paths after remount. Existing paths are never replaced.
for p in "$HELPER" "$PLUGIN"; do absent "$p" || fail "final path appeared during setup: $p"; done
if ! safe_dir "$TXBASE"; then absent "$TXBASE" || fail 'unsafe transaction base'; mkdir "$TXBASE" || fail 'cannot create transaction base'; safe_dir "$TXBASE" || fail 'unsafe transaction base'; fi
absent "$TX" || fail 'transaction path already exists'
mkdir "$TX" || fail 'cannot create transaction directory'
mkdir "$TX/helper" "$TX/plugin" || fail 'cannot create transaction subdirectories'
for f in bootstrap.npm nbtpm-inspect nbtpm nbtpm-boot-guard; do
    cp "$SRC/$f" "$TX/helper/$f" || fail "copy failed: $f"
    diff "$SRC/$f" "$TX/helper/$f" >/dev/null || fail "copy verification failed: $f"
done
for f in libNpmManager.so NpmManager.manifest NpmManager.xml NpmManager_ALL_Texts.zip NpmManager_ALL_Images.zip; do
    cp "$SRC/$f" "$TX/plugin/$f" || fail "copy failed: $f"
    diff "$SRC/$f" "$TX/plugin/$f" >/dev/null || fail "copy verification failed: $f"
done
chmod 755 "$TX/helper/nbtpm-inspect" "$TX/helper/nbtpm" "$TX/helper/nbtpm-boot-guard" || fail 'cannot set executable permissions'
chmod 600 "$TX/helper/bootstrap.npm" || fail 'cannot set bootstrap manifest permissions'
chmod 644 "$TX/plugin/libNpmManager.so" "$TX/plugin/NpmManager.manifest" "$TX/plugin/NpmManager.xml" "$TX/plugin/NpmManager_ALL_Texts.zip" "$TX/plugin/NpmManager_ALL_Images.zip" || fail 'cannot set resource permissions'
lines "operation=$OPERATION helper" > "$TX/helper/.nbtpm-operation" || fail 'cannot record helper ownership'
lines "operation=$OPERATION plugin" > "$TX/plugin/.nbtpm-operation" || fail 'cannot record plugin ownership'
chmod 755 "$TX/helper" "$TX/plugin" || fail 'cannot set directory permissions'

# The diagnostic executable is the only kit program this transaction runs.
capabilities=$("$TX/helper/nbtpm-inspect" capabilities) || fail 'staged diagnostic capability check failed'
[ "$capabilities" = 'NBTPM-INSPECT-2 fingerprint readonly' ] || fail 'diagnostic lacks required read-only checks'
inspect_output=$("$TX/helper/nbtpm-inspect" fingerprint) || fail 'staged diagnostic fingerprint failed'
fingerprint=${inspect_output#Fingerprint (NOT an approval): }
[ "$fingerprint" != "$inspect_output" ] || fail 'unexpected fingerprint output'
[ "${#fingerprint}" -eq 64 ] || fail 'unexpected fingerprint length'
case "$fingerprint" in *[!0-9a-f]*|'') fail 'unexpected fingerprint format';; esac
expected_line="Fingerprint (NOT an approval): $fingerprint"
[ "$inspect_output" = "$expected_line" ] || fail 'diagnostic returned unexpected output'

lines "NBTPM-DEVICE-1 $fingerprint deny-local-packages" > "$PROFILE_TMP" || fail 'cannot prepare device profile'
chmod 600 "$PROFILE_TMP" || fail 'cannot set profile permissions'
absent "$PROFILE" || fail 'device profile already exists'
profile_created=1
mv "$PROFILE_TMP" "$PROFILE" || fail 'cannot publish device profile'
lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=publishing-helper" "fingerprint=$fingerprint" > "$JOURNAL" || fail 'cannot update journal'
absent "$HELPER" || fail 'helper destination appeared'
lines "operation=$OPERATION helper" > "$OWN_HELPER" || fail 'cannot write helper publication intent'
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync helper publication intent'; fi
published_helper=1
mv "$TX/helper" "$HELPER" || fail 'cannot publish helper directory'
lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=publishing-plugin-last" "fingerprint=$fingerprint" > "$JOURNAL" || fail 'cannot update journal'
absent "$PLUGIN" || fail 'plugin destination appeared'
lines "operation=$OPERATION plugin" > "$OWN_PLUGIN" || fail 'cannot write plugin publication intent'
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync plugin publication intent'; fi
published_plugin=1
mv "$TX/plugin" "$PLUGIN" || fail 'cannot publish plugin directory'
for f in bootstrap.npm nbtpm-inspect nbtpm nbtpm-boot-guard; do diff "$SRC/$f" "$HELPER/$f" >/dev/null || fail "final helper verification failed: $f"; done
for f in libNpmManager.so NpmManager.manifest NpmManager.xml NpmManager_ALL_Texts.zip NpmManager_ALL_Images.zip; do diff "$SRC/$f" "$PLUGIN/$f" >/dev/null || fail "final plugin verification failed: $f"; done
[ "$(cat "$PROFILE")" = "NBTPM-DEVICE-1 $fingerprint deny-local-packages" ] || fail 'device profile verification failed'
lines "NBTPM-INSTALL-1" "operation=$OPERATION" "digest=$DIGEST" "phase=verified" "fingerprint=$fingerprint" > "$JOURNAL" || fail 'cannot update journal'
if command -v sync >/dev/null 2>&1; then sync || fail 'cannot sync completed install'; fi
finished=1
exit 0
