package uk.org.fancy.AndroidTvHomeKit.Philips;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvInputManager;
import android.media.tv.TvInputInfo;
import android.os.SystemClock;
import android.util.Log;
import uk.org.fancy.AndroidTvHomeKit.AndroidTvInputSources;
import uk.org.fancy.AndroidTvHomeKit.PollThread;
import uk.org.fancy.AndroidTvHomeKit.InputSourceManagerInterface;
import uk.org.fancy.AndroidTvHomeKit.InputSourceInterface;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvHttp;
import io.github.hapjava.HomekitCharacteristicChangeCallback;

public class InputSourceManager implements InputSourceManagerInterface, PollThread.PollInterface {
    private static final String TAG = "HomeKit:InputSourceManager";
    public final Television television;
    private final Collection<InputSourceInterface> inputSources = new LinkedList<InputSourceInterface>();
    private final HomeScreenInputSource homeScreenInputSource;
    private final Collection<XTvApplicationInputSource> xtvApplicationInputSources = new LinkedList<XTvApplicationInputSource>();
    private final Collection<TIFInputSource> tifInputSources = new LinkedList<TIFInputSource>();
    private volatile HomekitCharacteristicChangeCallback callback;
    private volatile InputSourceInterface lastInputSource;
    private long requestedAt = -2000;
    private long selectionRevision;
    private final String launcherPackage;

    public InputSourceManager(Television _television) {
        television = _television;

        homeScreenInputSource = new HomeScreenInputSource(this);
        inputSources.add(homeScreenInputSource);

        TvInputManager tvInputManager = television.service.getSystemService(TvInputManager.class);
        if (tvInputManager != null) {
            List<TvInputInfo> tifInputs = tvInputManager.getTvInputList();

            for (TvInputInfo tvInputInfo: tifInputs) {
                String id = tvInputInfo.getId();
                if (tvInputInfo.isHidden(television.service)) {
                    continue;
                }
                if (tvInputInfo.getType() == TvInputInfo.TYPE_HDMI && tvInputInfo.getParentId() != null) {
                    continue;
                }
                if (tvInputInfo.getType() != TvInputInfo.TYPE_HDMI &&
                    !id.contains("TunerInputService/HW0")) {
                    continue;
                }

                Log.i(TAG, "Registering TIF input source " + id);

                TIFInputSource tifInputSource = new TIFInputSource(this, tvInputInfo);
                tifInputSources.add(tifInputSource);
                inputSources.add(tifInputSource);
            }
        }

        PackageManager packages = television.service.getPackageManager();
        ResolveInfo launcher = packages.resolveActivity(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        );
        launcherPackage = launcher == null ? null : launcher.activityInfo.packageName;

        Set<String> registeredPackages = new HashSet<>();
        if (television.xtvhttp.hasCredentials()) {
            try {
                List<XTvHttp.Application> applications = television.xtvhttp.getApplications().get(3, TimeUnit.SECONDS);
                for (XTvHttp.Application app : applications) {
                    String packageName = app.intent.activity.packageName;
                    if (!AndroidTvInputSources.MEDIA_PACKAGES.contains(packageName) || !registeredPackages.add(packageName)) continue;
                    registerApplication(app, packages.getLeanbackLaunchIntentForPackage(packageName));
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException error) {
                Log.i(TAG, "Philips application list unavailable; using Android TV apps");
            }
        }

        for (String packageName : AndroidTvInputSources.MEDIA_PACKAGES) {
            if (registeredPackages.contains(packageName)) continue;
            Intent intent = packages.getLeanbackLaunchIntentForPackage(packageName);
            if (intent == null) continue;

            ComponentName component = intent.getComponent();
            if (component == null) continue;

            try {
                String label = packages.getActivityInfo(component, 0).loadLabel(packages).toString();
                XTvHttp.ApplicationIntent appIntent = television.xtvhttp.new ApplicationIntent(
                    packageName, component.getClassName(), intent.getAction()
                );
                XTvHttp.Application app = television.xtvhttp.new Application(
                    packageName, XTvHttp.ApplicationType.APP, label, 0, appIntent
                );
                registerApplication(app, intent);
            } catch (PackageManager.NameNotFoundException error) {
                Log.w(TAG, "Application became unavailable: " + packageName);
            }
        }
    }

    private void registerApplication(XTvHttp.Application app, Intent intent) {
        XTvApplicationInputSource source = new XTvApplicationInputSource(this, app, intent);
        xtvApplicationInputSources.add(source);
        inputSources.add(source);
    }

    public Collection<InputSourceInterface> getInputSources() {
        return inputSources;
    }

    private String getCurrentInputSourceId() {
        return television.getSystemProperty("persist.sys.inputid");
    }

    public synchronized CompletableFuture<InputSourceInterface> getActiveInput() {
        if (!television.xtvhttp.hasCredentials() || SystemClock.elapsedRealtime() - requestedAt < 2000) {
            return CompletableFuture.completedFuture(currentSource());
        }
        long revision = selectionRevision;
        return television.xtvhttp.getCurrentActivity().handle((activity, error) -> {
            InputSourceInterface observed = error == null ? resolveActivity(activity) : null;
            synchronized (this) {
                if (observed != null && revision == selectionRevision) lastInputSource = observed;
                return currentSource();
            }
        });
    }

    private InputSourceInterface currentSource() {
        return lastInputSource != null ? lastInputSource : homeScreenInputSource;
    }

    private InputSourceInterface resolveActivity(XTvHttp.Activity activity) {
        if (activity == null || activity.packageName == null
                || activity.packageName.isEmpty() || activity.packageName.equals("NA")) {
            return null;
        }

        if (activity.packageName.equals(launcherPackage) ||
            activity.packageName.equals("com.google.android.apps.tv.launcherx") ||
            activity.packageName.equals("com.google.android.tvlauncher") ||
            activity.packageName.contentEquals("io.cleanyourtv.ui")) {
            return homeScreenInputSource;
        }

        if (activity.packageName.contentEquals("com.droidtv.channels") ||
            activity.packageName.contentEquals("com.droidtv.settings") ||
            activity.packageName.contentEquals("com.android.tv.settings") ||
            activity.packageName.contentEquals("org.droidtv.philipstvdrawer") ||
            activity.packageName.contentEquals("android") ||
            activity.packageName.contentEquals("com.google.android.tv.remote.service") ||
            activity.packageName.contentEquals("com.google.android.apps.mediashell") ||
            activity.packageName.contentEquals("com.google.android.tvrecommendations")
        ) {
            return null;
        }

        if (activity.packageName.equals("org.droidtv.playtv") ||
            activity.packageName.equals("org.droidtv.zapster")) {
            String inputid = getCurrentInputSourceId();

            for (TIFInputSource inputSource: tifInputSources) {
                if (!inputSource.tvInputInfo.getId().equals(inputid)) continue;
                return inputSource;
            }
        }

        List<XTvApplicationInputSource> matchingApplicationInputSources = new LinkedList<XTvApplicationInputSource>();
        for (XTvApplicationInputSource inputSource: xtvApplicationInputSources) {
            if (inputSource.application.intent.activity.packageName.contentEquals(activity.packageName)) {
                if (activity.className != null &&
                    inputSource.application.intent.activity.className != null &&
                    inputSource.application.intent.activity.className.contentEquals(activity.className)) {
                    return inputSource;
                }
                matchingApplicationInputSources.add(inputSource);
            }
        }

        if (matchingApplicationInputSources.size() == 1) return matchingApplicationInputSources.get(0);

        return null;
    }

    public void setActiveInput(InputSourceInterface inputSource) {
        synchronized (this) {
            activateInput(inputSource);
        }
        notifyInputSelection();
    }

    synchronized long getSelectionRevision() {
        return selectionRevision;
    }

    void selectHomeAfterWake(long revision) {
        synchronized (this) {
            // Keep a source selected as part of the same operation or while the TV wakes.
            if (revision != selectionRevision || SystemClock.elapsedRealtime() - requestedAt < 2_000) return;
            activateInput(homeScreenInputSource);
        }
        notifyInputSelection();
    }

    private void activateInput(InputSourceInterface inputSource) {
        inputSource.activate();
        lastInputSource = inputSource;
        requestedAt = SystemClock.elapsedRealtime();
        selectionRevision++;
    }

    private void notifyInputSelection() {
        HomekitCharacteristicChangeCallback listener = callback;
        if (listener != null) listener.changed();
    }

    public void onSubscribe(HomekitCharacteristicChangeCallback _callback) {
        callback = _callback;
        television.service.pollThread.add(this);
    }

    public void onUnsubscribe() {
        television.service.pollThread.remove(this);
        callback = null;
    }

    public void poll() throws Exception {
        InputSourceInterface prev = this.lastInputSource;
        InputSourceInterface inputSource = getActiveInput().get();

        if (inputSource != prev) {
            Log.i(TAG, "Input source changed; now " + inputSource.getId());
            HomekitCharacteristicChangeCallback listener = callback;
            if (listener != null) listener.changed();
        }
    }
}
