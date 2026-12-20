package uk.org.fancy.AndroidTvHomeKit.Philips;

import android.content.Intent;
import android.provider.Settings;
import android.util.Log;
import uk.org.fancy.AndroidTvHomeKit.ApplicationInputSourceInterface;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvHttp;

public class XTvApplicationInputSource extends InputSource implements ApplicationInputSourceInterface {
    private static final String TAG = "HomeKit:XTvApplicationInputSource";
    private final InputSourceManager inputSourceManager;
    public final XTvHttp.Application application;
    private final Intent launchIntent;

    public XTvApplicationInputSource(InputSourceManager _inputSourceManager, XTvHttp.Application _application, Intent launchIntent) {
        super(_inputSourceManager);

        inputSourceManager = _inputSourceManager;
        application = _application;
        this.launchIntent = launchIntent;
    }

    public String getId() {
        return "XTvApplication:" + getApplicationId();
    }

    public String getApplicationId() {
        return application.id;
    }

    public String getName() {
        return application.label;
    }

    public InputSourceTypes getInputSourceType() {
        if ("org.droidtv.channels".equals(application.intent.activity.packageName)) {
            return InputSourceTypes.OTHER;
        } else if ("org.droidtv.contentexplorer".equals(application.intent.activity.packageName)) {
            return InputSourceTypes.USB;
        } else {
            return InputSourceTypes.APPLICATION;
        }
    }

    public boolean isConfigured() {
        return true;
    }

    public boolean getCurrentVisibilityState() {
        return true;
    }

    public String getConfiguredName() {
        return getName();
    }

    public void setConfiguredName(String name) {
        Log.i(TAG, "Set configured name " + getName() + " to " + name);
    }

    public void activate() {
        Log.i(TAG, "Activate XTvApplication " + getName());

        Television television = inputSourceManager.television;
        if (launchIntent != null && Settings.canDrawOverlays(television.service)) {
            television.launchAndroidActivity(new Intent(launchIntent));
        } else if (television.xtvhttp.hasCredentials()) {
            television.xtvhttp.launch(application.intent).exceptionally(error -> {
                if (launchIntent != null) television.launchAndroidActivity(new Intent(launchIntent));
                return null;
            });
        } else if (launchIntent != null) {
            television.launchAndroidActivity(new Intent(launchIntent));
        }
    }
}
