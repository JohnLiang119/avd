package com.mattpocock.avd;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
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
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.PlayerView;

import com.google.common.util.concurrent.ListenableFuture;

/**
 * 內建播放頁面：全螢幕播放下載結果，播放器在 {@link PlayerService}，所以關螢幕或切走仍繼續出聲；
 * 按返回則停止。播放速度在控制列的設定選單；播不動的格式可由右上角改用外部播放器。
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

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            playerView.setKeepScreenOn(isPlaying);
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

        final TextView external = new TextView(this);
        external.setText("外部播放器");
        external.setTextColor(Color.WHITE);
        external.setBackgroundColor(0x99000000);
        external.setFocusable(true);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        external.setPadding(pad, pad, pad, pad);
        external.setOnClickListener(v -> openExternally());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        params.setMargins(pad, pad, pad, pad);
        root.addView(external, params);
        playerView.setControllerVisibilityListener(
                (PlayerView.ControllerVisibilityListener) visibility -> external.setVisibility(visibility));

        setContentView(root);
        hideSystemBars();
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
            setVideoEnabled(true);
            controller.addListener(listener);
            playerView.setPlayer(controller);
            load();
        }, ContextCompat.getMainExecutor(this));
    }

    /** 同一個檔案已在播（從背景回來）就接著播，否則換片並從上次位置開始。 */
    private void load() {
        MediaItem current = controller.getCurrentMediaItem();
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
        if (controller != null) {
            // 返回鍵離開就停；電視按首頁鍵沒有通知列可控制，也停
            if (isFinishing() || isTv()) {
                controller.pause();
                if (isFinishing()) {
                    controller.stop();
                    controller.clearMediaItems();
                }
            } else {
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
        try {
            startActivity(intent);
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "沒有可開啟的外部播放器", Toast.LENGTH_LONG).show();
        }
    }
}
