package app.plait.broker.server;

import android.content.pm.ApplicationInfo;

import java.util.HashSet;
import java.util.Set;

import rikka.hidden.compat.PackageManagerApis;

/**
 * PlaitOS's own apps: built into the ROM (a system app, or an update Android accepted for one, which needs the same
 * key) and signed with one of the ROM's keys, as the Broker itself or the platform ("android") is. They get the
 * Normal and Ask tiers without being asked, and the functions only PlaitOS apps may use (reserved-port connections).
 * Gated, scoped (other apps) and Never stay as for every app.
 */
final class PlaitApps {
    private final String managerPackage;
    private volatile Set<String> romCerts;

    PlaitApps(String managerPackage) {
        this.managerPackage = managerPackage;
    }

    /** The certificates the ROM signs its apps with, as Identity reads them; read once (they change only with a new key). */
    private Set<String> romCerts() {
        Set<String> certs = romCerts;
        if (certs != null) return certs;
        certs = new HashSet<>();
        for (String pkg : new String[] {managerPackage, "android"}) {
            String cert = Identity.signingCert(pkg, 0);
            if (cert != null) certs.add(cert);
        }
        if (!certs.isEmpty()) romCerts = certs;
        return certs;
    }

    boolean contains(String pkg, int userId) {
        if (pkg == null) return false;
        ApplicationInfo ai = PackageManagerApis.getApplicationInfoNoThrow(pkg, 0, userId);
        if (ai == null || (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0) return false;
        String cert = Identity.signingCert(pkg, userId);
        return cert != null && romCerts().contains(cert);
    }
}
