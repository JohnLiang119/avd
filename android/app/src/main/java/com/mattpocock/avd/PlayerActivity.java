package com.mattpocock.avd;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

/**
 * 內建播放頁面：全螢幕播放下載結果，記住播放位置；播放速度在控制列的設定選單。
 * 播不動的格式可由右上角改用外部播放器。離開畫面即停止播放。
 */
public class PlayerActivity extends Activity {
    static final String EXTRA_MIME_TYPE = "mimeType";
    private static final String PREFS = "player_positions";

    private PlayerView playerView;
    private ExoPlayer player;
    private Uri uri;
    private String mimeType;
    private boolean playWhenReady = true;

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
    protected void onStart() {
        super.onStart();
        if (uri == null) return;
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .build();
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                playerView.setKeepScreenOn(isPlaying);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                Toast.makeText(PlayerActivity.this,
                        "無法播放，請改用外部播放器", Toast.LENGTH_LONG).show();
                playerView.showController();
            }
        });
        playerView.setPlayer(player);
        player.setMediaItem(MediaItem.fromUri(uri), prefs().getLong(uri.toString(), 0));
        player.setPlayWhenReady(playWhenReady);
        player.prepare();
    }

    @Override
    protected void onStop() {
        if (player != null) {
            long position = PlayerResume.positionToSave(player.getCurrentPosition(), player.getDuration());
            // 播放失敗時位置不可信，保留原本記的
            if (player.getPlayerError() == null) {
                if (position > 0) {
                    prefs().edit().putLong(uri.toString(), position).apply();
                } else {
                    prefs().edit().remove(uri.toString()).apply();
                }
            }
            playWhenReady = player.getPlayWhenReady();
            playerView.setPlayer(null);
            player.release();
            player = null;
        }
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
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
