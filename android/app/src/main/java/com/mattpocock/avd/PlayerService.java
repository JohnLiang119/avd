package com.mattpocock.avd;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放頁面背後的播放器：螢幕關閉或切到其他畫面仍繼續出聲，通知列可暫停與拖曳。
 * 播放位置在此記錄，因為畫面不在時只有這裡知道播到哪。
 */
public class PlayerService extends MediaSessionService {
    private static final String PREFS = "player_positions";
    private static final long SAVE_INTERVAL_MS = 10_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private MediaSession session;
    private static PlayerService instance;

    private final Runnable periodicSave = new Runnable() {
        @Override
        public void run() {
            savePosition();
            handler.postDelayed(this, SAVE_INTERVAL_MS);
        }
    };

    static long savedPosition(Context context, Uri uri) {
        return prefs(context).getLong(uri.toString(), 0);
    }

    /** 關掉播放畫面或小視窗時停止；須在主執行緒呼叫。 */
    static void stopPlayback() {
        if (instance == null) return;
        instance.savePosition();
        instance.player.pause();
        instance.player.stop();
        instance.player.clearMediaItems();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .build();
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                handler.removeCallbacks(periodicSave);
                if (isPlaying) {
                    handler.postDelayed(periodicSave, SAVE_INTERVAL_MS);
                } else {
                    savePosition();
                }
            }

            @Override
            public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
                updateSessionActivity(item);
            }
        });
        session = new MediaSession.Builder(this, player)
                .setCallback(new MediaSession.Callback() {
                    // 控制器傳過來的項目不含實際位址，依 mediaId 補回
                    @Override
                    public ListenableFuture<List<MediaItem>> onAddMediaItems(MediaSession s,
                            MediaSession.ControllerInfo controller, List<MediaItem> items) {
                        List<MediaItem> resolved = new ArrayList<>();
                        for (MediaItem item : items) {
                            resolved.add(item.buildUpon().setUri(item.mediaId).build());
                        }
                        return Futures.immediateFuture(resolved);
                    }
                })
                .build();
    }

    /** 點通知回到播放頁面。 */
    private void updateSessionActivity(@Nullable MediaItem item) {
        if (item == null || session == null) return;
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.setData(Uri.parse(item.mediaId));
        CharSequence title = item.mediaMetadata.title;
        if (title != null && title.toString().startsWith(PlayerActivity.AUDIO_MARK)) {
            intent.putExtra(PlayerActivity.EXTRA_MIME_TYPE, "audio/*");
        }
        session.setSessionActivity(PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }

    private void savePosition() {
        MediaItem item = player.getCurrentMediaItem();
        // 播放失敗或尚未就緒時位置不可信，保留原本記的
        if (item == null || player.getPlayerError() != null
                || player.getPlaybackState() == Player.STATE_IDLE
                || player.getPlaybackState() == Player.STATE_BUFFERING) {
            return;
        }
        long position = PlayerResume.positionToSave(player.getCurrentPosition(), player.getDuration());
        if (position > 0) {
            prefs(this).edit().putLong(item.mediaId, position).apply();
        } else {
            prefs(this).edit().remove(item.mediaId).apply();
        }
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        // 使用者把 App 滑掉就停止
        savePosition();
        pauseAllPlayersAndStopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(periodicSave);
        savePosition();
        session.release();
        player.release();
        session = null;
        instance = null;
        super.onDestroy();
    }
}
