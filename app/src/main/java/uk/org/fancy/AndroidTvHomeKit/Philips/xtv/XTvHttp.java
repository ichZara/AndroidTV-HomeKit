package uk.org.fancy.AndroidTvHomeKit.Philips.xtv;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ConnectException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.List;
import java.util.LinkedList;
import javax.json.Json;
import javax.json.JsonArray;
import javax.json.JsonObject;
import javax.json.JsonObjectBuilder;
import javax.json.JsonValue;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.os.SystemClock;
import android.util.Log;
import org.asynchttpclient.AsyncHttpClient;
import org.asynchttpclient.DefaultAsyncHttpClient;
import org.asynchttpclient.DefaultAsyncHttpClientConfig;
import org.asynchttpclient.Dsl;
import org.asynchttpclient.Realm;
import org.asynchttpclient.Response;
import org.asynchttpclient.uri.Uri;

public class XTvHttp {
    private final static String TAG = "HomeKit:XTvHttp";
    private static final String LOCAL_API = "https://127.0.0.1:1926/6/";
    private final ConnectivityManager connectivity;
    private volatile Realm realm;
    protected final AsyncHttpClient http = new DefaultAsyncHttpClient(
        new DefaultAsyncHttpClientConfig.Builder()
            .setUseInsecureTrustManager(true)
            .setConnectTimeout(1000)
            .setRequestTimeout(3000)
            .setMaxRequestRetry(0)
            .build()
    );
    public final XTvAmbilightHttp ambilight = new XTvAmbilightHttp(this);

    public XTvHttp(Context context, String username, String password) {
        connectivity = context.getSystemService(ConnectivityManager.class);
        setUser(username, password);
    }

    private String apiUrl(String path) {
        // Some Philips firmware exposes control endpoints only on the TV's LAN address.
        Network network = connectivity == null ? null : connectivity.getActiveNetwork();
        LinkProperties link = network == null ? null : connectivity.getLinkProperties(network);
        if (link != null) {
            for (LinkAddress linkAddress : link.getLinkAddresses()) {
                InetAddress address = linkAddress.getAddress();
                if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                    return "https://" + address.getHostAddress() + ":1926/6/" + path;
                }
            }
        }
        return LOCAL_API + path;
    }

    public void setUser(String username, String password) {
        realm = username == null || username.isEmpty() || password == null || password.isEmpty()
            ? null
            : Dsl.digestAuthRealm(username, password).build();
    }

    public boolean hasCredentials() {
        return realm != null;
    }

    public void close() throws IOException {
        http.close();
    }

    public enum PairResult {
        ACCEPTED,
        EXPIRED,
        REJECTED
    }

    public static class PairSession {
        public final String deviceId;
        private final JsonObject device;
        public final String authKey;
        private final int timestamp;
        private final int timeoutSeconds;
        private final boolean legacy;
        private final String grantUrl;
        private final long receivedAt = SystemClock.elapsedRealtime();

        private PairSession(String deviceId, JsonObject device, String authKey, int timestamp, int timeoutSeconds,
                            boolean legacy, String grantUrl) {
            this.deviceId = deviceId;
            this.device = device;
            this.authKey = authKey;
            this.timestamp = timestamp;
            this.timeoutSeconds = timeoutSeconds;
            this.legacy = legacy;
            this.grantUrl = grantUrl;
        }

        public boolean hasTimeout() {
            return timeoutSeconds > 0;
        }

        public long remainingMillis() {
            return Math.max(0, timeoutSeconds * 1000L - elapsedMillis());
        }

        private long elapsedMillis() {
            return SystemClock.elapsedRealtime() - receivedAt;
        }
    }

    public CompletableFuture<PairSession> pairRequest(String deviceId, String deviceName) {
        JsonObject device = Json.createObjectBuilder()
            .add("device_name", deviceName)
            .add("device_os", "Android")
            .add("app_name", "AndroidTvHomeKit")
            .add("type", "native")
            .add("app_id", "uk.org.fancy.AndroidTvHomeKit")
            .add("id", deviceId)
            .build();
        return requestPairSession(deviceId, device, LOCAL_API + "pair/request", LOCAL_API + "pair/grant", true)
            .handle((session, error) -> {
                Throwable cause = error instanceof CompletionException ? error.getCause() : error;
                if (cause instanceof ConnectException) return null;
                if (error != null) throw new CompletionException(cause);
                return session;
            })
            .thenCompose(session -> session != null ? CompletableFuture.completedFuture(session)
                : requestPairSession(deviceId, device, apiUrl("pair/request"), apiUrl("pair/grant"), false));
    }

    private CompletableFuture<PairSession> requestPairSession(String deviceId, JsonObject device, String requestUrl,
                                                               String grantUrl, boolean legacy) {
        JsonArray scope = Json.createArrayBuilder().add("read").add("write").add("control").build();
        JsonObjectBuilder reqBody = Json.createObjectBuilder().add("device", device);
        if (legacy) {
            reqBody.add("scope", scope);
        } else {
            reqBody.add("access", Json.createObjectBuilder().add("scope", scope));
        }
        StringWriter writer = new StringWriter();
        Json.createWriter(writer).write(reqBody.build());
        return http.preparePost(requestUrl)
            .addHeader("Content-Type", "application/json")
            .setBody(writer.toString())
            .execute()
            .toCompletableFuture()
            .thenApply(response -> {
                if (legacy && (response.getStatusCode() == 404 || response.getStatusCode() == 405)) return null;
                String body = requireSuccess(response, response.getUri().toUrl()).getResponseBody();
                JsonObject obj = Json.createReader(new StringReader(body)).readObject();
                String errorId = obj.getString("error_id", "");
                if (!"SUCCESS".equals(errorId)) {
                    throw new RuntimeException("pair/request failed: " + errorId + " " + obj.getString("error_text", ""));
                }
                int timeoutSeconds = obj.getInt("timeout", 0);
                Log.i(TAG, "Philips " + (legacy ? "local" : "network") + " pairing window reported as "
                    + timeoutSeconds + " seconds");
                return new PairSession(
                    deviceId, device, obj.getString("auth_key"), obj.getInt("timestamp"), timeoutSeconds, legacy, grantUrl
                );
            });
    }

    public CompletableFuture<PairResult> pairGrant(PairSession session, String pin) {
        if (session.hasTimeout() && session.remainingMillis() == 0) {
            return CompletableFuture.completedFuture(PairResult.EXPIRED);
        }
        Log.i(TAG, "Philips pairing confirmation submitted after " + session.elapsedMillis() + " ms");
        String signature = XTvUtil.generatePairSignature(session.timestamp, pin.trim(), session.legacy);
        JsonObject grantBody = Json.createObjectBuilder()
            .add("auth", Json.createObjectBuilder()
                .add(session.legacy ? "auth_AppId" : "auth_appId", "1")
                .add("pin", pin.trim())
                .add("auth_timestamp", session.timestamp)
                .add("auth_signature", signature)
            )
            .add("device", session.device)
            .build();
        StringWriter writer = new StringWriter();
        Json.createWriter(writer).write(grantBody);
        String grantUrl = session.grantUrl;
        String requestBody = writer.toString();
        // Fetch the TV's Digest challenge before sending the one-time confirmation.
        return http.prepareGet(grantUrl)
            .execute()
            .toCompletableFuture()
            .thenCompose(challenge -> {
                if (session.hasTimeout() && session.remainingMillis() == 0) {
                    return CompletableFuture.completedFuture(null);
                }
                return http.preparePost(grantUrl)
                    .setRequestTimeout(10000)
                    .setRealm(pairingRealm(session, grantUrl, challenge))
                    .addHeader("Content-Type", "application/json")
                    .setBody(requestBody)
                    .execute()
                    .toCompletableFuture();
            })
            .thenApply(response -> {
                if (response == null) return PairResult.EXPIRED;
                Log.i(TAG, "Philips pairing confirmation HTTP " + response.getStatusCode());
                String body = requireSuccess(response, response.getUri().toUrl()).getResponseBody();
                JsonObject result = Json.createReader(new StringReader(body)).readObject();
                String outcome = result.getString("error_id", "");
                if ("SUCCESS".equals(outcome)) {
                    Log.i(TAG, "Philips pairing accepted");
                    return PairResult.ACCEPTED;
                }
                Log.w(TAG, "Philips pairing rejected"
                    + (outcome.matches("[A-Z_]{1,48}") ? " (" + outcome + ")" : ""));
                return "TIMEOUT".equals(outcome) ? PairResult.EXPIRED : PairResult.REJECTED;
            });
    }

    private static Realm pairingRealm(PairSession session, String grantUrl, Response challenge) {
        for (String header : challenge.getHeaders().getAll("WWW-Authenticate")) {
            if (challenge.getStatusCode() == 401 && header.regionMatches(true, 0, "Digest ", 0, 7)) {
                return Dsl.digestAuthRealm(session.deviceId, session.authKey)
                    .setUri(Uri.create(grantUrl))
                    .setMethodName("POST")
                    .setUsePreemptiveAuth(true)
                    .parseWWWAuthenticateHeader(header)
                    .build();
            }
        }
        // On firmware that only challenges POST, the HTTP client handles its 401 response.
        return Dsl.digestAuthRealm(session.deviceId, session.authKey).build();
    }

    private static Response requireSuccess(Response response, String url) {
        int status = response.getStatusCode();
        if (status < 200 || status >= 300) {
            throw new IllegalStateException("Philips API returned HTTP " + status + " for " + url);
        }
        return response;
    }

    public CompletableFuture<Response> get(String path) {
        String url = apiUrl(path);
        return http.prepareGet(url)
            .setRealm(realm)
            .execute()
            .toCompletableFuture()
            .thenApply(response -> requireSuccess(response, url));
    }

    public CompletableFuture<Response> post(String path, JsonObject object) {
        StringWriter writer = new StringWriter();
        Json.createWriter(writer).write(object);
        return post(path, "application/json", writer.toString());
    }

    public CompletableFuture<Response> post(String path, String mimeType, String body) {
        String url = apiUrl(path);
        return http.preparePost(url)
            .setRealm(realm)
            .addHeader("Content-Type", mimeType)
            .setBody(body)
            .execute()
            .toCompletableFuture()
            .thenApply(response -> requireSuccess(response, url));
    }

    public class System {
        public final String menulanguage;
        public final String name;
        public final String country;
        public final String serialNumber;
        public final String softwareVersion;
        public final String model;
        public final String deviceId;
        public final String nettvVersion;
        public final String apiVersion;
        public final String osType;

        public System(Response response) {
            String body = response.getResponseBody();
            JsonObject system = Json.createReader(new StringReader(body)).readObject();

            menulanguage = system.getString("menulanguage", "");
            name = system.getString("name", "Philips TV");
            country = system.getString("country", "");
            serialNumber = XTvUtil.decrypt(system.getString("serialnumber_encrypted", null));
            softwareVersion = XTvUtil.decrypt(system.getString("softwareversion_encrypted", null));
            model = XTvUtil.decrypt(system.getString("model_encrypted", null));
            deviceId = XTvUtil.decrypt(system.getString("deviceid_encrypted", null));
            nettvVersion = system.getString("nettvversion", "");
            JsonObject apiVersionObject = system.getJsonObject("api_version");
            apiVersion = apiVersionObject != null ? (
                Integer.toString(apiVersionObject.getInt("Major", 6)) + "." +
                Integer.toString(apiVersionObject.getInt("Minor", 0)) + "." +
                Integer.toString(apiVersionObject.getInt("Patch", 0))
            ) : "6.0.0";
            osType = system.getString("os_type", "");
        }
    }

    public CompletableFuture<System> getSystem() {
        return this.get("system").thenApply(response -> new System(response));
    }

    public enum PowerState {
        ON,
        STANDBY,
        STANDBY_WAKE_LOCK,
    }

    public CompletableFuture<PowerState> getPowerState() {
        return this.get("powerstate").thenApply(response -> {
            String body = response.getResponseBody();
            Log.d(TAG, "Got /powerstate response " + body);
            JsonObject powerstate = Json.createReader(new StringReader(body)).readObject();

            switch (powerstate.getString("powerstate", "On")) {
                case "On": return PowerState.ON;
                default: case "Standby": return PowerState.STANDBY;
                case "StandbyKeep": return PowerState.STANDBY_WAKE_LOCK;
            }
        });
    }

    public CompletableFuture<Object> setPowerState(PowerState powerState) {
        return this.post("powerstate", Json.createObjectBuilder()
            .add("powerstate", powerState == PowerState.ON ? "On" :
                powerState == PowerState.STANDBY_WAKE_LOCK ? "StandbyKeep" :
                "Standby"
            ).build()
        ).thenApply(response -> {
            Log.d(TAG, "POST /powerstate response " + response.getResponseBody());
            return null;
        });
    }

    public class Application {
        public final String label;
        public final ApplicationIntent intent;
        public final int order;
        public final String id;
        public final ApplicationType type;

        public Application(String id, ApplicationType type, String label, int order, ApplicationIntent intent) {
            this.label = label;
            this.intent = intent;
            this.order = order;
            this.id = id;
            this.type = type;
        }

        public Application(JsonObject application) {
            label = application.getString("label", "");
            JsonObject intentObject = application.getJsonObject("intent");
            JsonObject componentObject = intentObject.getJsonObject("component");
            intent = new ApplicationIntent(
                componentObject.getString("packageName", ""),
                componentObject.getString("className", ""),
                intentObject.getString("action", "")
            );
            order = application.getInt("order", 0);
            id = application.getString("id", "");
            type = "game".equals(application.getString("type", "")) ? ApplicationType.GAME : ApplicationType.APP;
        }
    }

    public class ApplicationIntent {
        public final Activity activity;
        public final String action;

        public ApplicationIntent(String packageName, String className, String action) {
            this.activity = new Activity(packageName, className);
            this.action = action;
        }
    }

    public class Activity {
        public final String packageName;
        public final String className;

        public Activity(String packageName, String className) {
            this.packageName = packageName;
            this.className = className;
        }

        public Activity(JsonObject activity) {
            this.packageName = activity.getString("packageName", "");
            String cls = activity.getString("className", "NA");
            this.className = "NA".equals(cls) ? null : cls;
        }
    }

    public enum ApplicationType {
        APP,
        GAME,
    }

    public CompletableFuture<List<Application>> getApplications() {
        return this.get("applications").thenApply(response -> {
            String body = response.getResponseBody();

            JsonObject applicationsObject = Json.createReader(new StringReader(body)).readObject();
            List<Application> applications = new LinkedList<Application>();

            for (JsonValue application: applicationsObject.getJsonArray("applications")) {
                if (!(application instanceof JsonObject)) continue;

                applications.add(new Application((JsonObject) application));
            }

            return applications;
        });
    }

    public CompletableFuture<Activity> getCurrentActivity() {
        return this.get("activities/current").thenApply(response -> {
            String body = response.getResponseBody();
            Log.d(TAG, "Got /activities/current response " + body);

            JsonObject activity = Json.createReader(new StringReader(body)).readObject();

            return new Activity(activity.getJsonObject("component"));
        });
    }

    public CompletableFuture<Object> launch(ApplicationIntent intent) {
        return this.post("activities/launch", Json.createObjectBuilder()
            .add("intent", Json.createObjectBuilder()
                .add("component", Json.createObjectBuilder()
                    .add("packageName", intent.activity.packageName)
                    .add("className", intent.activity.className != null ? intent.activity.className : ""))
                .add("action", intent.action)
            ).build()
        ).thenApply(response -> {
            Log.d(TAG, "POST /activities/launch response " + response.getResponseBody());
            return null;
        });
    }

    public class AudioSettings {
        public final int MINIMUM_VOLUME;
        public final int MAXIMUM_VOLUME;
        public final boolean mute;
        public final int volume;

        public AudioSettings(int min, int max, boolean mute, int volume) {
            this.MINIMUM_VOLUME = min;
            this.MAXIMUM_VOLUME = max;
            this.mute = mute;
            this.volume = volume;
        }

        public AudioSettings(JsonObject audio) {
            MINIMUM_VOLUME = audio.getInt("min", 0);
            MAXIMUM_VOLUME = audio.getInt("max", 60);
            mute = audio.getBoolean("muted", false);
            volume = audio.getInt("current", 0);
        }
    }

    public CompletableFuture<AudioSettings> getAudioSettings() {
        return this.get("audio/volume").thenApply(response -> {
            String body = response.getResponseBody();
            return new AudioSettings(Json.createReader(new StringReader(body)).readObject());
        });
    }

    public CompletableFuture<Object> setAudioSettings(boolean mute, int volume) {
        return this.post("audio/volume", Json.createObjectBuilder()
            .add("muted", mute)
            .add("current", volume)
            .build()
        ).thenApply(response -> {
            Log.d(TAG, "POST /audio/volume response " + response.getResponseBody());
            return null;
        });
    }

    public CompletableFuture<Boolean> getMute() {
        return getAudioSettings().thenApply(audio -> audio.mute);
    }

    public CompletableFuture<Object> setMute(boolean mute) {
        return getAudioSettings().thenCompose(audio -> setAudioSettings(mute, audio.volume));
    }

    public CompletableFuture<Integer> getVolume() {
        return getAudioSettings().thenApply(audio -> audio.volume);
    }

    public CompletableFuture<Object> setVolume(int volume) {
        return getAudioSettings().thenCompose(audio -> setAudioSettings(audio.mute, volume));
    }

    public class RemoteKey {
        public static final String STANDBY = "Standby";
        public static final String CURSOR_UP = "CursorUp";
        public static final String CURSOR_DOWN = "CursorDown";
        public static final String CURSOR_LEFT = "CursorLeft";
        public static final String CURSOR_RIGHT = "CursorRight";
        public static final String CONFIRM = "Confirm";
        public static final String BACK = "Back";
        public static final String EXIT = "Exit";
        public static final String TV = "WatchTV";
        public static final String HOME = "Home";
        public static final String SOURCE = "Source";
        public static final String LIST = "List";
        public static final String FIND = "Find";
        public static final String OPTIONS = "Options";
        public static final String ADJUST = "Adjust";
        public static final String COLOUR_RED = "RedColour";
        public static final String COLOUR_GREEN = "GreenColour";
        public static final String COLOUR_YELLOW = "YellowColour";
        public static final String COLOUR_BLUE = "BlueColour";
        public static final String PLAY = "Play";
        public static final String PLAY_PAUSE = "PlayPause";
        public static final String PAUSE = "Pause";
        public static final String FAST_FORWARD = "FastForward";
        public static final String STOP = "Stop";
        public static final String REWIND = "Rewind";
        public static final String RECORD = "Record";
        public static final String CHANNEL_UP = "ChannelStepUp";
        public static final String CHANNEL_DOWN = "ChannelStepDown";
        public static final String DIGIT_0 = "Digit0";
        public static final String DIGIT_1 = "Digit1";
        public static final String DIGIT_2 = "Digit2";
        public static final String DIGIT_3 = "Digit3";
        public static final String DIGIT_4 = "Digit4";
        public static final String DIGIT_5 = "Digit5";
        public static final String DIGIT_6 = "Digit6";
        public static final String DIGIT_7 = "Digit7";
        public static final String DIGIT_8 = "Digit8";
        public static final String DIGIT_9 = "Digit9";
        public static final String DOT = "Dot";
        public static final String VOLUME_UP = "VolumeUp";
        public static final String VOLUME_DOWN = "VolumeDown";
        public static final String MUTE = "Mute";
        public static final String TELETEXT = "Teletext";
        public static final String SUBTITLES = "Subtitle";
        public static final String CLOSED_CAPTIONS = "ClosedCaption";
        public static final String TV_GUIDE = "TvGuide";
        public static final String INFO = "Info";
        public static final String AMBILIGHT = "AmbilightOnOff";
        public static final String VIEW_MODE = "Viewmode";
        public static final String _3D_FORMAT = "3dFormat";
        public static final String MULTIVIEW = "Multiview";
        public static final String PICTURE_STYLE = "PictureStyle";
        public static final String _3D_DEPTH = "3dDepth";
        public static final String SOUND_STYLE = "SoundStyle";
        public static final String SURROUND_MODE = "SurroundMode";
        public static final String HEADPHONES_VOLUME = "HeadphonesVolume";
        public static final String _2_PLAYER_GAMING = "2PlayerGaming";
        public static final String SETUP = "Setup";
        public static final String WHITE_COLOUR = "WhiteColour";
        public static final String POWER_ON = "PowerOn";
        public static final String POWER_OFF = "PowerOff";
        public static final String ONLINE = "Online";
        public static final String SMART_TV = "SmartTV";
        public static final String MENU = "PhilipsMenu";
    }

    public CompletableFuture<Object> keypress(String key) {
        return this.post("input/key", Json.createObjectBuilder()
            .add("key", key)
            .build()
        ).thenApply(response -> {
            Log.d(TAG, "POST /input/key response " + response.getResponseBody());
            return null;
        });
    }
}
