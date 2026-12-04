# Network shares (Plait)

`app.plait.shares`: folders shared from computers and NASes on the network, SMB 2/3 (Windows, macOS, Samba),
NFSv3 (Linux, NASes), SFTP, FTP/FTPS and WebDAV (Nextcloud), as storage roots in Files and in every app's file picker.

- **Add a share:** servers that announce themselves (`_smb._tcp` over mDNS) are offered; otherwise type the
  address (`nas.local`, `192.168.1.20`, `host:port`, `\\pc\Share`). Sign in as a guest or with an account. The
  server's folder shares are listed to tick (DCE/RPC srvsvc); when it won't list them, type the share's name.
- **In Files:** each share is a root under Storage providers (`SharesProvider`, authority
  `app.plait.shares.documents`). Browse, open, save, create, rename, move within a share and delete. Files open in
  place through a proxy file descriptor (reads and writes go to the server), not downloaded first.
- **NFS** (`nfs/`: ONC RPC, portmap, MOUNT v3, NFSv3 over TCP, AUTH_SYS): the export list comes from the server's
  mount service; the phone says it is the user and group ID you enter (NFS has no password). Servers accept only
  connections from reserved ports (< 1024) by default; Plait Broker opens those for PlaitOS's own apps
  (`TX_RESERVED_SOCKET`, Broker 0.43), so this needs Network shares built into the ROM. Otherwise (an adb install, an
  older ROM) it connects from an ordinary port, which servers accept for exports with the `insecure` option. Servers
  without READDIRPLUS are listed with READDIR and LOOKUP.
- **SFTP** (sshj): random-access reads and writes; the server's key fingerprint is shown when adding, kept with the
  share, and a different key is refused. Android's cut-down "BC" provider is replaced by the full Bouncy Castle.
- **FTP / FTPS** (Commons Net) and **WebDAV** (OkHttp): reads stream from an offset (REST / Range) and restart when
  Files seeks; writes go to a scratch file in the cache and are uploaded whole on close (neither protocol writes
  inside a file). WebDAV takes the folder's URL; `http://` is allowed for home networks.
- **Passwords** are kept encrypted with a key in the phone's keystore (`ShareStore`).

Libraries: [smbj](https://github.com/hierynomus/smbj) (Apache 2.0), [smbj-rpc / dcerpc](https://github.com/rapid7/smbj-rpc)
(BSD-3-Clause), Bouncy Castle (MIT-style; NTLM's MD4 and SMB 3 signing, which Android's JCE lacks).

## Build

    ANDROID_HOME=~/Android/Sdk ./gradlew assembleRelease
    apksigner sign --ks ~/plait-keys/plait-shares.p12 --ks-pass file:$HOME/plait-keys/plait-shares.pass \
        --out build/Plait-Shares.apk app/build/outputs/apk/release/app-release-unsigned.apk

## Tests against a real server

`SmbTest` runs against a Samba on this computer and is skipped when nothing listens. A throwaway one, as a
normal user (no root) on port 4450 with a share `Test`:

    smbd -F --no-process-group -s /path/to/smb.conf     # smb ports = 4450; dirs under the test folder; [Test] path = ...
    pdbedit -s /path/to/smb.conf -a -u "$USER" -t        # an account (a Samba guest run without root is read-only)
    SMB_TEST_USER=$USER SMB_TEST_PASS=... ./gradlew testDebugUnitTest

`NfsTest` runs against unfs3 (built from source, run as a normal user without a portmapper):

    echo "/path/to/export (rw,insecure)" > exports
    unfsd -d -u -p -t -s -n 20490 -m 20491 -e exports
    NFS_TEST_EXPORT=/path/to/export NFS_TEST_UID=$(id -u) NFS_TEST_GID=$(id -g) ./gradlew testDebugUnitTest

`ProtocolsTest` runs SFTP, FTP and WebDAV against rclone serving one folder three ways:

    rclone serve sftp DIR --addr :2022 --user plait --pass $PASS
    rclone serve ftp DIR --addr :2121 --passive-port 30000-30020 --user plait --pass $PASS
    rclone serve webdav DIR --addr :8088 --user plait --pass $PASS
    DAV_TEST_PASS=$PASS ./gradlew testDebugUnitTest

For the phone to reach them, the firewall must let the port in from the LAN (`sudo ufw allow from 192.168.1.0/24 to any port 4450,20490,20491 proto tcp`).
