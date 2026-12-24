package com.mattpocock.avd;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.PlayerView;

import com.google.common.util.concurrent.ListenableFuture;

/**
 * 內建播放頁面：全螢幕播放下載結果，播放器在 {@link PlayerService}，所以關螢幕或切走仍繼續出聲。
 * 按返回、「小視窗」或首頁鍵縮成子母畫面，App 其他功能照常使用；關掉小視窗才停止。
 * 純音訊沒有小視窗，返回後在背景繼續播。電視與不支援子母畫面的裝置，返回即停止。
 * 播放速度在控制列的設定選單；播不動的格式可改用外部播放器。
 */
public class PlayerActivity extends Activity {
    static final String EXTRA_MIME_TYPE = "mimeType";
    /** 通知標題前綴，讓服務知道這是純音訊 */
    static final String AUDIO_MARK = "♪ ";

    private PlayerView playerView;
    private ListenableFuture<MediaController> controllerFuture;
    private MediaController controller;
    private Uri uri;
    private String mimeType;
    private View overlay;
    private TextView pipButton;
    private TextView hideButton;
    /** 只聽聲音：畫面全黑、不解影像 */
    private boolean videoHidden;
    private boolean stopped;
    private boolean leftPip;
    private boolean openingExternal;

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            // 只聽聲音時讓螢幕照常自動關閉
            playerView.setKeepScreenOn(isPlaying && !videoHidden);
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            Toast.makeText(PlayerActivity.this, "無法播放，請改用外部播放器", Toast.LENGTH_LONG).show();
            playerView.showController();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uri = getIntent().getData();
        mimeType = getIntent().getStringExtra(EXTRA_MIME_TYPE);
        if (uri == null) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        playerView = new PlayerView(this);
        playerView.setShowNextButton(false);
        playerView.setShowPreviousButton(false);
        // 純音訊沒有畫面，控制列常駐
        if (mimeType != null && mimeType.startsWith("audio/")) {
            playerView.setControllerShowTimeoutMs(0);
            playerView.setControllerHideOnTouch(false);
        }
        root.addView(playerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        final LinearLayout buttons = new LinearLayout(this);
        if (canPip()) {
            pipButton = button("小視窗", pad, v -> minimize());
            buttons.addView(pipButton);
        }
        if (!isAudio()) {
            hideButton = button("隱藏畫面", pad, v -> setVideoHidden(!videoHidden));
            buttons.addView(hideButton);
        }
        buttons.addView(button("外部播放器", pad, v -> openExternally()));
        overlay = buttons;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        params.setMargins(pad, pad, pad, pad);
        root.addView(buttons, params);
        playerView.setControllerVisibilityListener(
                (PlayerView.ControllerVisibilityListener) visibility -> overlay.setVisibility(visibility));

        setContentView(root);
        hideSystemBars();
    }

    private TextView button(String text, int pad, View.OnClickListener onClick) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        // 膠囊形；電視遙控器選到時加白框
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, pill(pad, true));
        background.addState(new int[0], pill(pad, false));
        view.setBackground(background);
        view.setFocusable(true);
        view.setPadding(pad * 5 / 6, pad / 3, pad * 5 / 6, pad / 3);
        view.setOnClickListener(onClick);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(pad * 2 / 3);
        view.setLayoutParams(params);
        return view;
    }

    private static GradientDrawable pill(int radius, boolean focused) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x80000000);
        shape.setCornerRadius(radius * 4);
        if (focused) shape.setStroke(Math.max(2, radius / 6), Color.WHITE);
        return shape;
    }

    private boolean isAudio() {
        return mimeType != null && mimeType.startsWith("audio/");
    }

    private boolean canPip() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isAudio() && !videoHidden && !isTv()
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    /** 縮成小視窗；系統不給（例如使用者關掉權限）時回傳 false。 */
    private boolean enterPip() {
        if (!canPip() || controller == null || controller.getPlayerError() != null) return false;
        PictureInPictureParams.Builder params = new PictureInPictureParams.Builder();
        VideoSize size = controller.getVideoSize();
        if (size.width > 0 && size.height > 0) {
            // 系統只接受 1:2.39 到 2.39:1
            float ratio = Math.max(0.42f, Math.min(2.39f, (float) size.width / size.height));
            params.setAspectRatio(new Rational(Math.round(ratio * 1000), 1000));
        }
        try {
            return enterPictureInPictureMode(params.build());
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private void minimize() {
        if (!enterPip()) {
            Toast.makeText(this, "無法開啟小視窗，請確認系統允許子母畫面", Toast.LENGTH_LONG).show();
        }
    }

    private void close() {
        PlayerService.stopPlayback();
        finishAndRemoveTask();
    }

    @Override
    public void onBackPressed() {
        if (enterPip()) return;
        if ((isAudio() || videoHidden) && !isTv()) {
            moveTaskToBack(true);
            return;
        }
        close();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // 開外部播放器也算離開，不可因此縮成小視窗
        if (!openingExternal) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration config) {
        super.onPictureInPictureModeChanged(inPip, config);
        playerView.setUseController(!inPip);
        overlay.setVisibility(inPip ? View.GONE : View.VISIBLE);
        if (inPip) return;
        hideSystemBars();
        // 離開小視窗有兩種：放大（接著 onResume）與關閉（接著或已經 onStop）
        if (stopped) {
            close();
        } else {
            leftPip = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        leftPip = false;
        openingExternal = false;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getData() == null) return;
        setIntent(intent);
        uri = intent.getData();
        mimeType = intent.getStringExtra(EXTRA_MIME_TYPE);
        if (controller != null) load();
    }

    @Override
    protected void onStart() {
        super.onStart();
        stopped = false;
        if (uri == null) return;
        SessionToken token = new SessionToken(this, new ComponentName(this, PlayerService.class));
        final ListenableFuture<MediaController> future =
                new MediaController.Builder(this, token).buildAsync();
        controllerFuture = future;
        future.addListener(() -> {
            if (future != controllerFuture || future.isCancelled()) return;
            try {
                controller = future.get();
            } catch (Exception e) {
                Toast.makeText(this, "播放器啟動失敗", Toast.LENGTH_LONG).show();
                return;
            }
            setVideoEnabled(!videoHidden);
            controller.addListener(listener);
            playerView.setPlayer(controller);
            load();
        }, ContextCompat.getMainExecutor(this));
    }

    /** 同一個檔案已在播（從背景回來）就接著播，否則換片並從上次位置開始。 */
    private void load() {
        MediaItem current = controller.getCurrentMediaItem();
        if (current == null || !current.mediaId.equals(uri.toString())) {
            setVideoHidden(false);
        }
        if (current != null && current.mediaId.equals(uri.toString())
                && controller.getPlayerError() == null
                && controller.getPlaybackState() != Player.STATE_IDLE) {
            playerView.setKeepScreenOn(controller.isPlaying());
            return;
        }
        MediaItem item = new MediaItem.Builder()
                .setMediaId(uri.toString())
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title()).build())
                .build();
        controller.setMediaItem(item, PlayerService.savedPosition(this, uri));
        controller.prepare();
        controller.play();
    }

    private String title() {
        String name = uri.getLastPathSegment();
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
            } catch (Exception ignored) {
                // 查不到就用網址最後一段
            }
        }
        boolean audio = mimeType != null && mimeType.startsWith("audio/");
        return (audio ? AUDIO_MARK : "") + name;
    }

    private void setVideoHidden(boolean hidden) {
        videoHidden = hidden;
        if (hideButton != null) hideButton.setText(hidden ? "顯示畫面" : "隱藏畫面");
        // 全黑的小視窗沒有意義
        if (pipButton != null) pipButton.setVisibility(hidden ? View.GONE : View.VISIBLE);
        View surface = playerView.getVideoSurfaceView();
        if (surface != null) surface.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
        if (controller != null) {
            setVideoEnabled(!hidden);
            playerView.setKeepScreenOn(controller.isPlaying() && !hidden);
        }
    }

    /** 畫面看不到時不解影像，省電。 */
    private void setVideoEnabled(boolean enabled) {
        controller.setTrackSelectionParameters(controller.getTrackSelectionParameters()
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
                .build());
    }

    private boolean isTv() {
        UiModeManager manager = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        return manager != null
                && manager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    @Override
    protected void onStop() {
        stopped = true;
        if (leftPip) {
            close();
        }
        if (controller != null) {
            // 電視按首頁鍵沒有通知列可控制，暫停
            if (isTv()) {
                controller.pause();
            } else if (!isFinishing()) {
                setVideoEnabled(false);
            }
            controller.removeListener(listener);
            playerView.setPlayer(null);
            controller = null;
        }
        if (controllerFuture != null) {
            MediaController.releaseFuture(controllerFuture);
            controllerFuture = null;
        }
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }

    private void openExternally() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeType != null ? mimeType : "video/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        openingExternal = true;
        try {
            startActivity(intent);
            close();
        } catch (Exception e) {
            Toast.makeText(this, "沒有可開啟的外部播放器", Toast.LENGTH_LONG).show();
        }
    }
}
