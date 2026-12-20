package uk.org.fancy.AndroidTvHomeKit.Philips;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.Collections;
import java.util.List;
import java.util.LinkedList;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import uk.org.fancy.AndroidTvHomeKit.ActionSwitchService;
import uk.org.fancy.AndroidTvHomeKit.HomeKitService;
import uk.org.fancy.AndroidTvHomeKit.R;
import uk.org.fancy.AndroidTvHomeKit.TelevisionInterface;
import uk.org.fancy.AndroidTvHomeKit.TelevisionSpeaker;
import uk.org.fancy.AndroidTvHomeKit.VolumeDimmerService;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvHttp;
import io.github.hapjava.Service;

public class Television implements TelevisionInterface,
        TelevisionInterface.TelevisionSpeakerInterface,
        TelevisionInterface.RemoteInterface,
        TelevisionInterface.AdditionalServices {
    private static final String TAG = "HomeKit:Television";
    public static final String PREFS_NAME = "homekit_prefs";
    public static final String PREF_XTV_USER = "xtv_username";
    public static final String PREF_XTV_PASS = "xtv_password";
    private static final String PREF_LAST_PHILIPS_NAME = "last_philips_name";
    private static final String DEFAULT_USER = "";
    private static final String DEFAULT_PASS = "";

    public final HomeKitService service;
    public final XTvHttp xtvhttp;
    private final PowerState powerStateManager;
    private final InputSourceManager inputSourceManager;
    private final TelevisionSpeaker speaker;
    private CompletableFuture<Object> pendingKey = CompletableFuture.completedFuture(null);
    private final String name;
    private final String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "Android";
    private String model = Build.MODEL != null ? Build.MODEL : "Android TV";
    private String serialNumber = Build.SERIAL != null && !Build.UNKNOWN.equals(Build.SERIAL) ? Build.SERIAL : "ATV" + Integer.toHexString(Build.MODEL != null ? Build.MODEL.hashCode() : 0).toUpperCase(java.util.Locale.US);
    private String firmwareRevision = getSystemProperty("ro.tpvision.product.swversion", Build.DISPLAY);

    public Television(HomeKitService _service) {
        service = _service;
        SharedPreferences prefs = service.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String user = prefs.getString(PREF_XTV_USER, DEFAULT_USER);
        String pass = prefs.getString(PREF_XTV_PASS, DEFAULT_PASS);
        xtvhttp = new XTvHttp(service, user, pass);
        powerStateManager = new PowerState(this);
        inputSourceManager = new InputSourceManager(this);
        speaker = new TelevisionSpeaker(this);

        String philipsName = loadSystemDetails();
        if (philipsName != null) {
            prefs.edit().putString(PREF_LAST_PHILIPS_NAME, philipsName).apply();
        }
        // The system device name is available even if the Philips API is still starting.
        String androidName = Settings.Global.getString(service.getContentResolver(), Settings.Global.DEVICE_NAME);
        String fallbackName = model + " HomeKit";
        name = androidName != null && !androidName.trim().isEmpty()
            ? androidName.trim()
            : prefs.getString(PREF_LAST_PHILIPS_NAME, fallbackName);
    }

    public void saveCredentials(String username, String password) {
        xtvhttp.setUser(username, password);
        SharedPreferences prefs = service.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
            .putString(PREF_XTV_USER, username)
            .putString(PREF_XTV_PASS, password)
            .apply();
    }

    private String loadSystemDetails() {
        try {
            XTvHttp.System system = xtvhttp.getSystem().get(5, TimeUnit.SECONDS);

            if (system.model != null && !system.model.isEmpty()) model = system.model;
            if (system.serialNumber != null && !system.serialNumber.isEmpty()) serialNumber = system.serialNumber;
            if (system.softwareVersion != null && !system.softwareVersion.isEmpty()) {
                firmwareRevision = system.softwareVersion;
            }
            return system.name == null || system.name.trim().isEmpty() ? null : system.name.trim();
        } catch (Exception err) {
            Log.w(TAG, "Using fallback system details (XTv /system error: " + err.toString() + ")");
            return null;
        }
    }

    public String getName() {
        return name;
    }

    public String getManufacturer() {
        return manufacturer;
    }

    public String getModel() {
        return model;
    }

    public String getSerialNumber() {
        return serialNumber;
    }

    public static String getSystemProperty(String property) {
        return getSystemProperty(property, null);
    }

    public static String getSystemProperty(String property, String _default) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method get = c.getMethod("get", String.class, String.class);
            String val = (String) get.invoke(c, property, _default);
            return (val != null && !val.isEmpty()) ? val : _default;
        } catch (Exception e) {
            return _default;
        }
    }

    public String getFirmwareRevision() {
        return firmwareRevision != null ? firmwareRevision : "1.0.0";
    }

    public List<Service> getAdditionalServices() {
        List<Service> services = new LinkedList<Service>();

        uk.org.fancy.AndroidTvHomeKit.Philips.Ambilight.Service ambilight =
            new uk.org.fancy.AndroidTvHomeKit.Philips.Ambilight.Service(this);
        services.add(ambilight);
        services.add(new ActionSwitchService("ambilight:follow-video",
            service.getString(R.string.ambilight_follow_video), ambilight::followVideo));
        services.add(new VolumeDimmerService(service.getString(R.string.tv_volume), speaker));

        return Collections.unmodifiableList(services);
    }

    public PowerState getPowerStateManager() {
        return powerStateManager;
    }

    public InputSourceManager getInputSourceManager() {
        return inputSourceManager;
    }

    public TelevisionSpeaker getSpeaker() {
        return speaker;
    }

    public synchronized CompletableFuture<Object> keypress(String key) {
        pendingKey = pendingKey.handle((result, error) -> null)
            .thenCompose(ignored -> {
                if (xtvhttp.hasCredentials()) {
                    return xtvhttp.keypress(key);
                }
                CompletableFuture<Object> unavailable = new CompletableFuture<>();
                unavailable.completeExceptionally(new IllegalStateException("Advanced Philips pairing is required"));
                return unavailable;
            });
        return pendingKey;
    }

    public void openHome() {
        keypress(XTvHttp.RemoteKey.HOME).exceptionally(error -> {
            launchAndroidActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
            return null;
        });
    }

    public void launchAndroidActivity(Intent intent) {
        try {
            service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException error) {
            Log.w(TAG, "Android could not launch " + intent.getComponent(), error);
        }
    }

    public void sendRemoteKey(RemoteKey hapkey) {
        if (hapkey == null) return;
        if (hapkey == RemoteKey.INFORMATION) {
            openHome();
            return;
        }

        String key = getXTvRemoteKey(hapkey);
        if (key != null) {
            Log.i(TAG, "Send remote key " + hapkey);
            keypress(key).whenComplete((result, error) -> {
                if (error != null) {
                    Log.w(TAG, "Philips did not accept remote key " + hapkey, error);
                }
            });
        }
    }

    private String getXTvRemoteKey(RemoteKey key) {
        switch (key) {
            default:
                return null;
            case REWIND:
                return XTvHttp.RemoteKey.REWIND;
            case FAST_FORWARD:
                return XTvHttp.RemoteKey.FAST_FORWARD;
            case ARROW_UP:
                return XTvHttp.RemoteKey.CURSOR_UP;
            case ARROW_DOWN:
                return XTvHttp.RemoteKey.CURSOR_DOWN;
            case ARROW_LEFT:
                return XTvHttp.RemoteKey.CURSOR_LEFT;
            case ARROW_RIGHT:
                return XTvHttp.RemoteKey.CURSOR_RIGHT;
            case SELECT:
                return XTvHttp.RemoteKey.CONFIRM;
            case BACK:
                return XTvHttp.RemoteKey.BACK;
            case EXIT:
                return XTvHttp.RemoteKey.EXIT;
            case PLAY_PAUSE:
                return XTvHttp.RemoteKey.PLAY_PAUSE;
        }
    }
}
