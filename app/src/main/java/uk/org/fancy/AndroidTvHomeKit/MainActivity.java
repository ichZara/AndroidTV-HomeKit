package uk.org.fancy.AndroidTvHomeKit;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.UUID;
import uk.org.fancy.AndroidTvHomeKit.Philips.Television;
import uk.org.fancy.AndroidTvHomeKit.Philips.xtv.XTvHttp;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ImageView qrImageView;
    private TextView pinTextView;
    private TextView statusDetailsView;
    private TextView xtvStatusView;
    private AlertDialog philipsPinDialog;
    private boolean confirmingPhilipsPin;
    private Button pairXtvButton;
    private Button inputPermissionButton;
    private Button controlPermissionButton;
    private Button philipsStandbyButton;
    private String lastRenderedPin = null;

    private final Runnable pollUiRunnable = new Runnable() {
        @Override
        public void run() {
            updateStatusUi();
            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        startHomeKitService();
        setContentView(buildDashboardView());
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(pollUiRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(pollUiRunnable);
    }

    private void startHomeKitService() {
        Intent serviceIntent = new Intent(this, HomeKitService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            getResources().getDisplayMetrics()
        );
    }

    private View buildDashboardView() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.parseColor("#0D1117"));
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(48), dp(36), dp(48), dp(36));

        // Left Card: QR Code & Setup PIN
        LinearLayout leftCard = new LinearLayout(this);
        leftCard.setOrientation(LinearLayout.VERTICAL);
        leftCard.setGravity(Gravity.CENTER);
        leftCard.setPadding(dp(28), dp(28), dp(28), dp(28));
        GradientDrawable leftBg = new GradientDrawable();
        leftBg.setColor(Color.parseColor("#161B22"));
        leftBg.setCornerRadius(dp(20));
        leftBg.setStroke(dp(1), Color.parseColor("#30363D"));
        leftCard.setBackground(leftBg);

        TextView qrHeader = new TextView(this);
        qrHeader.setText(getString(R.string.setup_code));
        qrHeader.setTextColor(Color.WHITE);
        qrHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        qrHeader.setTypeface(Typeface.DEFAULT_BOLD);
        qrHeader.setGravity(Gravity.CENTER);
        leftCard.addView(qrHeader);

        TextView qrSub = new TextView(this);
        qrSub.setText(getString(R.string.setup_instructions));
        qrSub.setTextColor(Color.parseColor("#8B949E"));
        qrSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        qrSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        subLp.topMargin = dp(6);
        subLp.bottomMargin = dp(16);
        leftCard.addView(qrSub, subLp);

        qrImageView = new ImageView(this);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(dp(220), dp(220));
        leftCard.addView(qrImageView, qrLp);

        pinTextView = new TextView(this);
        pinTextView.setText(R.string.service_starting);
        pinTextView.setTextColor(Color.parseColor("#58A6FF"));
        pinTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        pinTextView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        pinTextView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        pinLp.topMargin = dp(14);
        leftCard.addView(pinTextView, pinLp);

        LinearLayout.LayoutParams leftCardLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f);
        leftCardLp.rightMargin = dp(28);
        root.addView(leftCard, leftCardLp);

        // Right Card: Status & Controls
        LinearLayout rightCard = new LinearLayout(this);
        rightCard.setOrientation(LinearLayout.VERTICAL);
        rightCard.setGravity(Gravity.CENTER_VERTICAL);
        rightCard.setPadding(dp(32), dp(28), dp(32), dp(28));
        GradientDrawable rightBg = new GradientDrawable();
        rightBg.setColor(Color.parseColor("#161B22"));
        rightBg.setCornerRadius(dp(20));
        rightBg.setStroke(dp(1), Color.parseColor("#30363D"));
        rightCard.setBackground(rightBg);

        LinearLayout dashboardControls = new LinearLayout(this);
        dashboardControls.setOrientation(LinearLayout.VERTICAL);
        rightCard.addView(dashboardControls);

        TextView statusTitleView = new TextView(this);
        statusTitleView.setText(getString(R.string.dashboard_title, getString(R.string.app_name), BuildConfig.VERSION_NAME));
        statusTitleView.setTextColor(Color.WHITE);
        statusTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        statusTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        dashboardControls.addView(statusTitleView);

        statusDetailsView = new TextView(this);
        statusDetailsView.setText(getString(R.string.service_starting));
        statusDetailsView.setTextColor(Color.parseColor("#C9D1D9"));
        statusDetailsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams detailsLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        detailsLp.topMargin = dp(12);
        dashboardControls.addView(statusDetailsView, detailsLp);

        xtvStatusView = new TextView(this);
        xtvStatusView.setText(getString(R.string.philips_checking));
        xtvStatusView.setTextColor(Color.parseColor("#7EE787"));
        xtvStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams xtvLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        xtvLp.topMargin = dp(8);
        xtvLp.bottomMargin = dp(20);
        dashboardControls.addView(xtvStatusView, xtvLp);

        pairXtvButton = createActionButton(getString(R.string.philips_pair), "#238636");
        pairXtvButton.setOnClickListener(v -> startPhilipsApiPairing());
        dashboardControls.addView(pairXtvButton, createButtonLayoutParams());

        Button resetHomeKitButton = createActionButton(getString(R.string.homekit_reset), "#1F6FEB");
        resetHomeKitButton.setOnClickListener(v -> {
            if (HomeKitService.instance != null) {
                HomeKitService.instance.resetHomeKitPairings();
                Toast.makeText(this, getString(R.string.homekit_reset_done), Toast.LENGTH_LONG).show();
                updateStatusUi();
            }
        });
        dashboardControls.addView(resetHomeKitButton, createButtonLayoutParams());

        inputPermissionButton = createActionButton(getString(R.string.allow_input_shortcuts), "#30363D");
        inputPermissionButton.setOnClickListener(view -> openInputPermissionSettings());
        dashboardControls.addView(inputPermissionButton, createButtonLayoutParams());

        if (AndroidTvTelevision.isTcl() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            controlPermissionButton = createActionButton(getString(R.string.allow_tv_control), "#30363D");
            controlPermissionButton.setOnClickListener(view -> showControlSettings());
            dashboardControls.addView(controlPermissionButton, createButtonLayoutParams());
        }
        if (PhilipsStandbyException.isAvailable(this)) {
            philipsStandbyButton = createActionButton(getString(R.string.philips_standby_title), "#30363D");
            philipsStandbyButton.setOnClickListener(view -> confirmPhilipsStandbyException());
            dashboardControls.addView(philipsStandbyButton, createButtonLayoutParams());
        }
        LinearLayout.LayoutParams rightCardLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.35f);
        root.addView(rightCard, rightCardLp);

        if (AndroidTvTelevision.isTcl()) {
            xtvStatusView.setVisibility(View.GONE);
            pairXtvButton.setVisibility(View.GONE);
            resetHomeKitButton.requestFocus();
        } else {
            pairXtvButton.requestFocus();
        }
        return root;
    }

    private LinearLayout.LayoutParams createButtonLayoutParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(10);
        return lp;
    }

    private Button createActionButton(String text, String hexColor) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btn.setPadding(dp(18), dp(12), dp(18), dp(12));
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);

        GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor(hexColor));
        normalBg.setCornerRadius(dp(10));

        GradientDrawable focusedBg = new GradientDrawable();
        focusedBg.setColor(Color.parseColor(hexColor));
        focusedBg.setCornerRadius(dp(10));
        focusedBg.setStroke(dp(3), Color.WHITE);

        btn.setBackground(normalBg);
        btn.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(hasFocus ? focusedBg : normalBg));
        return btn;
    }

    private void renderQrForPin(String pin) {
        if (pin == null || pin.equals(lastRenderedPin)) return;
        lastRenderedPin = pin;
        pinTextView.setText(pin);
        try {
            String uri = HomeKitSetupPayload.generateSetupUri(pin, 31, HomeKitSetupPayload.DEFAULT_SETUP_ID);
            Bitmap bmp = Qr.encode(uri).toBitmap(dp(220));
            qrImageView.setImageBitmap(bmp);
        } catch (Exception e) {
            // Ignore QR error
        }
    }

    private void openInputPermissionSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, R.string.input_permission_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void updateStatusUi() {
        inputPermissionButton.setVisibility(Settings.canDrawOverlays(this) ? View.GONE : View.VISIBLE);
        HomeKitService svc = HomeKitService.instance;
        if (svc == null) {
            statusDetailsView.setText(getString(R.string.service_starting));
            return;
        }

        AuthInfo auth = svc.getAuthInfo();
        if (svc.isStarted() && auth != null) {
            renderQrForPin(auth.getPin());
        }

        TelevisionInterface tv = svc.implementation;
        String serviceStatus = svc.isStarted()
            ? getString(R.string.service_running, HomeKitService.PORT)
            : getString(R.string.service_starting);
        String pairingStatus = getString(auth != null && auth.isPaired() ? R.string.homekit_paired : R.string.homekit_unpaired);
        String status = getString(R.string.dashboard_status, serviceStatus, pairingStatus);
        if (tv != null) {
            String tvName = getString(R.string.dashboard_tv_name, tv.getName(), tv.getModel());
            status = getString(R.string.dashboard_status, tvName, status);
        }
        statusDetailsView.setText(status);

        if (tv instanceof Television) {
            boolean hasCreds = ((Television) tv).xtvhttp.hasCredentials();
            xtvStatusView.setText(hasCreds ? R.string.philips_paired : R.string.philips_unpaired);
            xtvStatusView.setTextColor(Color.parseColor(hasCreds ? "#7EE787" : "#FFA657"));
        }
        if (philipsStandbyButton != null && svc.philipsStandbyException != null
                && hasWindowFocus() && svc.philipsStandbyException.shouldOfferSetup()) {
            confirmPhilipsStandbyException();
        }
    }

    private void showControlSettings() {
        HomeKitService service = HomeKitService.instance;
        if (service == null || !(service.implementation instanceof AndroidTvTelevision)) return;
        LocalAdbNavigation navigation = ((AndroidTvTelevision) service.implementation).adbNavigation;
        String[] options = {
            getString(R.string.control_accessibility),
            getString(navigation.isEnabled() ? R.string.control_adb_disable : R.string.control_adb_enable)
        };
        new AlertDialog.Builder(this).setTitle(R.string.allow_tv_control).setItems(options, (dialog, option) -> {
            if (option == 0) {
                openAccessibilitySettings(R.string.control_permission_unavailable);
            } else if (navigation.isEnabled()) {
                navigation.disable();
            } else {
                confirmLocalAdb(navigation);
            }
        }).show();
    }

    private void confirmPhilipsStandbyException() {
        HomeKitService service = HomeKitService.instance;
        if (service == null || service.philipsStandbyException == null) return;
        new AlertDialog.Builder(this).setTitle(R.string.philips_standby_title)
            .setMessage(R.string.philips_standby_description)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, (dialog, choice) -> {
                philipsStandbyButton.setEnabled(false);
                service.philipsStandbyException.enable().whenComplete((ignored, error) -> runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    philipsStandbyButton.setEnabled(true);
                    Toast.makeText(this, error == null ? R.string.philips_standby_ready : R.string.philips_standby_error,
                        Toast.LENGTH_LONG).show();
                    if (error != null) android.util.Log.w("HomeKit:MainActivity", "Standby setup failed", error);
                }));
            }).show();
    }

    private void confirmLocalAdb(LocalAdbNavigation navigation) {
        new AlertDialog.Builder(this).setTitle(R.string.control_adb_enable).setMessage(R.string.control_adb_description)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, (dialog, button) -> {
                controlPermissionButton.setEnabled(false);
                navigation.enable().whenComplete((ignored, error) -> runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    controlPermissionButton.setEnabled(true);
                    Toast.makeText(this, error == null ? R.string.control_adb_ready : R.string.control_adb_error,
                        Toast.LENGTH_LONG).show();
                    if (error != null) android.util.Log.w("HomeKit:MainActivity", "ADB navigation authorization failed", error);
                }));
            }).show();
    }

    private void openAccessibilitySettings(int instructions) {
        Intent accessibility = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        android.content.ComponentName target = accessibility.resolveActivity(getPackageManager());
        try {
            if (target != null && !"com.google.android.tv.frameworkpackagestubs".equals(target.getPackageName())) {
                startActivity(accessibility);
                return;
            }
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (ActivityNotFoundException error) {
            android.util.Log.w("HomeKit:MainActivity", "Could not open Android TV settings", error);
        }
        Toast.makeText(this, instructions, Toast.LENGTH_LONG).show();
    }

    private void startPhilipsApiPairing() {
        HomeKitService svc = HomeKitService.instance;
        if (svc == null || !(svc.implementation instanceof Television)) {
            Toast.makeText(this, getString(R.string.service_starting), Toast.LENGTH_SHORT).show();
            return;
        }

        Television tv = (Television) svc.implementation;
        String newDeviceId = "hk_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        pairXtvButton.setEnabled(false);
        Toast.makeText(this, getString(R.string.philips_pair_request), Toast.LENGTH_SHORT).show();

        tv.xtvhttp.pairRequest(newDeviceId, "AndroidTvHomeKit").whenComplete((session, err) ->
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (err != null || session == null) {
                    pairXtvButton.setEnabled(true);
                    Toast.makeText(this, R.string.philips_pair_error, Toast.LENGTH_LONG).show();
                    return;
                }
                handler.postDelayed(() -> {
                    if (!isFinishing() && !isDestroyed()) showPhilipsPinDialog(tv, session);
                }, 1200);
            }));
    }

    private void completePhilipsPairing(Television tv, XTvHttp.PairSession session, String pin) {
        pairXtvButton.setEnabled(false);
        tv.xtvhttp.pairGrant(session, pin).whenComplete((result, err) -> {
            if (result == XTvHttp.PairResult.ACCEPTED) {
                tv.saveCredentials(session.deviceId, session.authKey);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                confirmingPhilipsPin = false;
                pairXtvButton.setEnabled(true);
                pairXtvButton.requestFocus();
                updateStatusUi();
                int message = R.string.philips_pin_error;
                if (err != null) message = R.string.philips_confirm_error;
                else if (result == XTvHttp.PairResult.ACCEPTED) message = R.string.philips_pair_done;
                else if (result == XTvHttp.PairResult.EXPIRED) message = R.string.philips_pin_expired;
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void showPhilipsPinDialog(Television tv, XTvHttp.PairSession session) {
        if (session.hasTimeout() && session.remainingMillis() == 0) {
            pairXtvButton.setEnabled(true);
            Toast.makeText(this, R.string.philips_pin_expired, Toast.LENGTH_LONG).show();
            return;
        }

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(R.string.philips_pin_hint);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(4)});

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.philips_pin_title)
            .setMessage(getString(R.string.philips_pin_message))
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.setView(input, dp(24), 0, dp(24), 0);
        philipsPinDialog = dialog;
        boolean canFloat = Settings.canDrawOverlays(this);
        if (canFloat) {
            dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.getWindow().setGravity(Gravity.END | Gravity.BOTTOM);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException error) {
            philipsPinDialog = null;
            pairXtvButton.setEnabled(true);
            Toast.makeText(this, R.string.philips_confirm_error, Toast.LENGTH_LONG).show();
            return;
        }
        dialog.getWindow().setLayout(getResources().getDisplayMetrics().widthPixels * 2 / 5,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        input.requestFocus();

        Runnable submitPin = () -> {
            String pin = input.getText().toString();
            if (!pin.matches("[0-9]{4}")) {
                input.setError(getString(R.string.philips_pin_hint));
                return;
            }
            confirmingPhilipsPin = true;
            dialog.dismiss();
            completePhilipsPairing(tv, session, pin);
        };
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> submitPin.run());
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            submitPin.run();
            return true;
        });

        CountDownTimer timer = session.hasTimeout() ? new CountDownTimer(session.remainingMillis(), 1000) {
            @Override
            public void onTick(long millis) {
                dialog.setMessage(getString(R.string.philips_pin_message) + "\n"
                    + getString(R.string.philips_pin_countdown, (millis + 999) / 1000));
            }

            @Override
            public void onFinish() {
                dialog.dismiss();
                Toast.makeText(MainActivity.this, R.string.philips_pin_expired, Toast.LENGTH_LONG).show();
            }
        } : null;
        dialog.setOnDismissListener(ignored -> {
            if (timer != null) timer.cancel();
            philipsPinDialog = null;
            if (!confirmingPhilipsPin) {
                pairXtvButton.setEnabled(true);
                pairXtvButton.requestFocus();
            }
        });
        if (timer != null) timer.start();
    }

    @Override
    protected void onDestroy() {
        if (philipsPinDialog != null) philipsPinDialog.dismiss();
        super.onDestroy();
    }
}
