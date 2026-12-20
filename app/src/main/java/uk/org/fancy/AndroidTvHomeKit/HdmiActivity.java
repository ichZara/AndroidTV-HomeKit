package uk.org.fancy.AndroidTvHomeKit;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.media.tv.TvView;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

public final class HdmiActivity extends Activity {
    static final String EXTRA_INPUT_ID = "uk.org.fancy.AndroidTvHomeKit.HDMI_INPUT_ID";
    private TvView tvView;
    private TextView status;
    private String inputId;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Color.BLACK);
        tvView = new TvView(this);
        screen.addView(tvView, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(20);
        status.setVisibility(View.GONE);
        screen.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(screen);

        tvView.setCallback(new TvView.TvInputCallback() {
            @Override public void onVideoAvailable(String id) {
                if (id.equals(inputId)) status.setVisibility(View.GONE);
            }

            @Override public void onVideoUnavailable(String id, int reason) {
                if (id.equals(inputId) && reason != TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING) {
                    showStatus(R.string.hdmi_no_signal);
                }
            }

            @Override public void onConnectionFailed(String id) {
                if (id.equals(inputId)) showStatus(R.string.hdmi_unavailable);
            }

            @Override public void onDisconnected(String id) {
                if (id.equals(inputId)) showStatus(R.string.hdmi_unavailable);
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        tune(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        tune(intent);
    }

    @Override
    protected void onStop() {
        inputId = null;
        tvView.reset();
        super.onStop();
    }

    private void tune(Intent intent) {
        String requestedInput = intent.getStringExtra(EXTRA_INPUT_ID);
        TvInputManager inputs = getSystemService(TvInputManager.class);
        TvInputInfo input = inputs == null || requestedInput == null ? null : inputs.getTvInputInfo(requestedInput);
        if (input == null || input.getType() != TvInputInfo.TYPE_HDMI) {
            showStatus(R.string.hdmi_unavailable);
            return;
        }
        if (requestedInput.equals(inputId)) return;
        inputId = requestedInput;
        status.setVisibility(View.GONE);
        tvView.tune(inputId, TvContract.buildChannelUriForPassthroughInput(inputId));
    }

    private void showStatus(int message) {
        status.setText(message);
        status.setVisibility(View.VISIBLE);
    }
}
