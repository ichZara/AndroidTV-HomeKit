package uk.org.fancy.AndroidTvHomeKit;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.util.Log;
import io.github.hapjava.HomekitCharacteristicChangeCallback;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import uk.org.fancy.AndroidTvHomeKit.InputSourceInterface.InputSourceTypes;

public final class AndroidTvInputSources implements InputSourceManagerInterface {
    public static final List<String> MEDIA_PACKAGES = Collections.unmodifiableList(Arrays.asList(
        "com.google.android.youtube.tv",
        "com.netflix.ninja",
        "com.amazon.amazonvideo.livingroom",
        "com.disney.disneyplus",
        "com.apple.atve.androidtv.appletv",
        "com.spotify.tv.android",
        "com.wbd.stream",
        "com.wbd.hbomax",
        "com.globo.globotv",
        "com.hbo.hbonow",
        "com.google.android.youtube.tvunplugged"
    ));

    private static final String TAG = "HomeKit:AndroidTvInputs";
    private final List<InputSourceInterface> sources;
    private volatile InputSourceInterface lastSelection;
    private volatile HomekitCharacteristicChangeCallback callback;

    public AndroidTvInputSources(HomeKitService service) {
        List<InputSourceInterface> inputs = new ArrayList<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        inputs.add(new LaunchInput(service, "HomeScreen", service.getString(R.string.android_tv_home),
            InputSourceTypes.HOME_SCREEN, home));

        PackageManager packages = service.getPackageManager();
        TvInputManager tvInputs = service.getSystemService(TvInputManager.class);
        if (tvInputs != null) {
            for (TvInputInfo input : tvInputs.getTvInputList()) {
                if (input.getType() != TvInputInfo.TYPE_HDMI || input.getParentId() != null || input.isHidden(service)) {
                    continue;
                }
                Intent intent = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(input.getId()));
                if (intent.resolveActivity(packages) == null) {
                    intent = new Intent(service, HdmiActivity.class).putExtra(HdmiActivity.EXTRA_INPUT_ID, input.getId());
                }
                inputs.add(new HdmiInput(service, input, intent));
            }
        }

        for (String packageName : MEDIA_PACKAGES) {
            Intent intent = packages.getLeanbackLaunchIntentForPackage(packageName);
            if (intent == null) continue;
            ResolveInfo activity = packages.resolveActivity(intent, 0);
            if (activity != null) {
                inputs.add(new AppInput(service, packageName, activity.loadLabel(packages).toString(), intent));
            }
        }

        sources = Collections.unmodifiableList(inputs);
        lastSelection = inputs.get(0);
    }

    @Override
    public List<InputSourceInterface> getInputSources() {
        return sources;
    }

    @Override
    public CompletableFuture<InputSourceInterface> getActiveInput() {
        return CompletableFuture.completedFuture(lastSelection);
    }

    @Override
    public synchronized void setActiveInput(InputSourceInterface source) {
        try {
            source.activate();
            lastSelection = source;
        } catch (ActivityNotFoundException | SecurityException error) {
            Log.w(TAG, "Android TV could not launch " + source.getId(), error);
            throw error;
        }
        HomekitCharacteristicChangeCallback listener = callback;
        if (listener != null) listener.changed();
    }

    @Override
    public void onSubscribe(HomekitCharacteristicChangeCallback callback) {
        this.callback = callback;
    }

    @Override
    public void onUnsubscribe() {
        callback = null;
    }

    private static class LaunchInput implements InputSourceInterface {
        private final HomeKitService service;
        private final String id;
        private final String label;
        private final InputSourceTypes type;
        private final Intent intent;

        LaunchInput(HomeKitService service, String id, String label, InputSourceTypes type, Intent intent) {
            this.service = service;
            this.id = id;
            this.label = label;
            this.type = type;
            this.intent = intent;
        }

        @Override public String getId() { return id; }
        @Override public String getName() { return label; }
        @Override public InputSourceTypes getInputSourceType() { return type; }
        @Override public boolean isConfigured() { return true; }
        @Override public boolean getCurrentVisibilityState() { return true; }
        @Override public String getConfiguredName() { return label; }
        @Override public void setConfiguredName(String name) {}

        @Override
        public void activate() {
            service.startActivity(new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private static final class AppInput extends LaunchInput implements ApplicationInputSourceInterface {
        private final String packageName;

        AppInput(HomeKitService service, String packageName, String label, Intent intent) {
            super(service, "AndroidApp:" + packageName, label, InputSourceTypes.APPLICATION, intent);
            this.packageName = packageName;
        }

        @Override public String getApplicationId() { return packageName; }
    }

    private static final class HdmiInput extends LaunchInput implements TIFInputSourceInterface {
        private final String inputId;

        HdmiInput(HomeKitService service, TvInputInfo input, Intent intent) {
            super(service, "TIF:" + input.getId(), labelFor(service, input), InputSourceTypes.HDMI, intent);
            inputId = input.getId();
        }

        private static String labelFor(HomeKitService service, TvInputInfo input) {
            CharSequence label = input.loadCustomLabel(service);
            if (label == null || label.length() == 0) label = input.loadLabel(service);
            return label != null ? label.toString() : input.getId();
        }

        @Override public String getTifId() { return inputId; }
    }
}
