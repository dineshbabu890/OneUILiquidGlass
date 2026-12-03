package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.IBinder;
import android.os.RemoteException;

/**
 * Landscape Depth (addendum item 3): VexFwk {@code DEPTHMAP_PROCESSOR} (usecase 21), first stage:
 * an availability probe. No session is opened yet.
 *
 * <p>Contract, read in the VexFwk service APK (jadx 1.5.7, AIDL stubs; the client SDK is not in it):
 * <ul>
 *   <li>Entry: {@code com.samsung.android.vexfwk.service/.VexFwkBrokerService}, guarded by
 *       {@code com.samsung.android.vexfwk.service.permission.BIND_BROKER_SERVICE}.</li>
 *   <li>{@code IVexFwkManagerService.bindService(String, IVexFwkServiceConnection)} (code 1), then
 *       {@code IVexFwkSessionCallback.onCreated(IVexFwkSession)}.</li>
 *   <li>{@code IVexFwkSession}: configure(VexFwkSessionConfigRequest) = 1,
 *       processRequest(VexFwkSessionRequest[]) = 2, cancelRequest = 3, flush = 4, close = 5.</li>
 *   <li>Results: onConfigureDone, onProcessResult(VexFwkSessionResult[]).</li>
 *   <li>Params: VexFwkDepthMapParams (DepthModeType, DepthDataType, level, orientation) under
 *       metadata key {@code DEPTHMAP_PARAMS}.</li>
 * </ul>
 *
 * <p>Checked in the APKs: neither SystemUI, the AOD service nor Dressroom declares
 * {@code BIND_BROKER_SERVICE}. Whether SystemUI may bind anyway depends on that permission's
 * protection level and on {@code VexFwkAccessControlManager}; that is decided on the device, and
 * this probe logs it. Until it does, nothing here can block a wake or a draw: one asynchronous
 * attempt per process, unbound at once.
 */
final class VexFwkDepth {
    static final String PACKAGE = "com.samsung.android.vexfwk.service";
    static final String BROKER = PACKAGE + ".VexFwkBrokerService";
    static final String PERMISSION = PACKAGE + ".permission.BIND_BROKER_SERVICE";
    static final int USECASE_DEPTHMAP = 21;

    private static boolean probed;

    static synchronized void probe(Context context) {
        if (probed || context == null) return;
        probed = true;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        PackageManager pm = app.getPackageManager();
        String version;
        try {
            version = String.valueOf(pm.getPackageInfo(PACKAGE, 0).getLongVersionCode());
        } catch (PackageManager.NameNotFoundException e) {
            report("probe service=absent");
            return;
        }
        String protection;
        try {
            PermissionInfo info = pm.getPermissionInfo(PERMISSION, 0);
            protection = "0x" + Integer.toHexString(info.getProtection() | info.getProtectionFlags());
        } catch (PackageManager.NameNotFoundException e) {
            protection = "undeclared";
        }
        boolean held = app.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
        String head = "probe service=" + version + " permission=" + protection + " held=" + held;
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                String descriptor;
                try {
                    descriptor = binder == null ? "null" : binder.getInterfaceDescriptor();
                } catch (RemoteException e) {
                    descriptor = "remote:" + e.getClass().getSimpleName();
                }
                report(head + " bind=connected interface=" + descriptor);
                unbind(app, this);
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                // Probe only.
            }

            @Override public void onNullBinding(ComponentName name) {
                report(head + " bind=nullBinding");
                unbind(app, this);
            }
        };
        try {
            boolean ok = app.bindService(new Intent().setComponent(new ComponentName(PACKAGE, BROKER)), connection,
                    Context.BIND_AUTO_CREATE);
            if (!ok) {
                report(head + " bind=refused");
                unbind(app, connection);
            } else {
                report(head + " bind=pending");
            }
        } catch (SecurityException e) {
            report(head + " bind=securityException");
        } catch (RuntimeException e) {
            report(head + " bind=" + e.getClass().getSimpleName());
        }
    }

    /** R20: the latest probe result, repeated in CLOCK_PRODUCER_STATUS so a logcat clear does not lose it. */
    private static volatile String last = "notProbed";

    static String last() {
        return last;
    }

    static void report(String result) {
        last = result;
        ClockHooks.event("CLOCK_LANDSCAPE_DEPTH", result);
    }

    private static void unbind(Context app, ServiceConnection c) {
        try {
            app.unbindService(c);
        } catch (RuntimeException ignored) {
            // Not bound.
        }
    }

    private VexFwkDepth() {}
}
