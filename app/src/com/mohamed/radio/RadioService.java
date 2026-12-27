package com.mohamed.radio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RadioService extends Service {
    public static final String ACTION_PLAY = "com.mohamed.radio.PLAY";
    public static final String ACTION_TOGGLE = "com.mohamed.radio.TOGGLE";
    public static final String ACTION_STOP = "com.mohamed.radio.STOP";
    public static final String ACTION_SLEEP = "com.mohamed.radio.SLEEP";
    public static final String ACTION_NEXT = "com.mohamed.radio.NEXT";
    public static final String ACTION_PREV = "com.mohamed.radio.PREV";
    public static final String EXTRA_STATION = "station";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_INFO = "info";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_CATEGORY = "category";
    public static final String EXTRA_MINUTES = "minutes";

    public enum State { IDLE, BUFFERING, PLAYING, PAUSED, RECONNECTING, ERROR }

    public interface Listener { void onStateChanged(); }

    private static Listener listener;
    private static State state = State.IDLE;
    private static Stations.Station current;
    private static String errorText = "";
    private static String nowTitle = "";
    private static int sleepMinutes = 0;
    private static int retryAttempt = 0;

    public static State getState() { return state; }
    public static Stations.Station getCurrent() { return current; }
    public static String getErrorText() { return errorText; }
    public static String getNowTitle() { return nowTitle; }
    public static int getSleepMinutes() { return sleepMinutes; }
    public static int getRetryAttempt() { return retryAttempt; }
    public static void setListener(Listener l) { listener = l; }

    private MediaPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean resumeOnFocusGain = false;
    private boolean userPaused = false;
    private float volume = 1f;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable sleepRunnable, fadeRunnable, retryRunnable, stallRunnable;
    private volatile int session = 0;

    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
        @Override public void onAudioFocusChange(int change) {
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                resumeOnFocusGain = false;
                if (state == State.PLAYING) pausePlayback();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                resumeOnFocusGain = (state == State.PLAYING);
                if (state == State.PLAYING) pausePlayback();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                if (player != null) player.setVolume(0.2f, 0.2f);
            } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                if (player != null) player.setVolume(volume, volume);
                if (resumeOnFocusGain && state == State.PAUSED) {
                    resumeOnFocusGain = false;
                    startPlayback(current, true);
                }
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel("radio", "تشغيل الراديو",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("إشعار التحكم في تشغيل الراديو");
        nm.createNotificationChannel(ch);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_PLAY.equals(action)) {
            Stations.Station s = stationFromIntent(intent);
            if (s != null) startPlayback(s, true);
        } else if (ACTION_TOGGLE.equals(action)) {
            toggle();
        } else if (ACTION_NEXT.equals(action)) {
            stepStation(1);
        } else if (ACTION_PREV.equals(action)) {
            stepStation(-1);
        } else if (ACTION_STOP.equals(action)) {
            stopPlayback();
        } else if (ACTION_SLEEP.equals(action)) {
            setSleepTimer(intent.getIntExtra(EXTRA_MINUTES, 0));
        }
        return START_STICKY;
    }

    private Stations.Station stationFromIntent(Intent intent) {
        String url = intent.getStringExtra(EXTRA_URL);
        String id = intent.getStringExtra(EXTRA_STATION);
        if (url != null && !url.isEmpty()) {
            return new Stations.Station(
                    id == null ? "custom_" + Math.abs(url.hashCode()) : id,
                    intent.getStringExtra(EXTRA_NAME) == null ? "محطة" : intent.getStringExtra(EXTRA_NAME),
                    intent.getStringExtra(EXTRA_INFO) == null ? "" : intent.getStringExtra(EXTRA_INFO),
                    url,
                    intent.getStringExtra(EXTRA_CATEGORY),
                    true);
        }
        return StationStore.find(this, id);
    }

    private void stepStation(int dir) {
        List<Stations.Station> all = StationStore.all(this);
        if (all.isEmpty()) return;
        int idx = -1;
        if (current != null) {
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id.equals(current.id)) { idx = i; break; }
            }
        }
        int next = idx < 0 ? 0 : (idx + dir + all.size()) % all.size();
        startPlayback(all.get(next), true);
    }

    private void requestFocus() {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener)
                .build();
        audioManager.requestAudioFocus(focusRequest);
    }

    private void startPlayback(final Stations.Station station, boolean resetRetries) {
        if (station == null) return;
        if (resetRetries) { retryAttempt = 0; cancelRetry(); }
        userPaused = false;
        current = station;
        errorText = "";
        if (resetRetries) nowTitle = "";
        volume = 1f;
        setState(State.BUFFERING);
        // نوع صريح mediaPlayback (أندرويد 10+) كما في المانيفست؛
        // أندرويد 14+ يشترط النوع لخدمات المقدمة مع targetSdk حديث.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            startForeground(1, buildNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(1, buildNotification());
        }
        requestFocus();
        releasePlayer();
        final int mySession = ++session;
        player = new MediaPlayer();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer mp) {
                if (mySession != session) return;
                cancelStallWatchdog();
                retryAttempt = 0;
                mp.setVolume(volume, volume);
                mp.start();
                setState(State.PLAYING);
                StationStore.recordPlayed(RadioService.this, station);
                updateNotification();
                startIcyPolling(station, mySession);
            }
        });
        player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                if (mySession == session && !userPaused) scheduleReconnect();
                return true;
            }
        });
        player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer mp) {
                // انتهاء البث فجأة = انقطاع؛ أعد الاتصال تلقائيًا
                if (mySession == session && !userPaused && state != State.IDLE) scheduleReconnect();
            }
        });
        player.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(MediaPlayer mp, int what, int extra) {
                if (mySession != session) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START && state == State.PLAYING) {
                    setState(State.BUFFERING); updateNotification(); armStallWatchdog(mySession);
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END && state == State.BUFFERING) {
                    cancelStallWatchdog();
                    setState(State.PLAYING); updateNotification();
                }
                return false;
            }
        });
        try {
            player.setDataSource(station.url);
            player.prepareAsync();
            armStallWatchdog(mySession);
        } catch (Exception e) {
            scheduleReconnect();
        }
        updateWidget();
    }

    /** إعادة اتصال تلقائية بفواصل متزايدة: 2،5،10،20،30،60 ثانية ثم كل 60. */
    private void scheduleReconnect() {
        if (current == null || userPaused) return;
        cancelStallWatchdog();
        retryAttempt++;
        if (retryAttempt > 12) {
            errorText = "تعذر الاتصال بالمحطة بعد محاولات كثيرة. تأكد من الإنترنت واضغط إعادة المحاولة.";
            setState(State.ERROR);
            updateNotification(); updateWidget();
            return;
        }
        int[] delays = {2, 5, 10, 20, 30, 60};
        int delay = delays[Math.min(retryAttempt - 1, delays.length - 1)];
        setState(State.RECONNECTING);
        updateNotification(); updateWidget();
        cancelRetry();
        final Stations.Station target = current;
        retryRunnable = new Runnable() {
            @Override public void run() {
                if (!userPaused && current == target) startPlayback(target, false);
            }
        };
        handler.postDelayed(retryRunnable, delay * 1000L);
    }

    private void cancelRetry() {
        if (retryRunnable != null) handler.removeCallbacks(retryRunnable);
        retryRunnable = null;
    }

    private void armStallWatchdog(final int mySession) {
        cancelStallWatchdog();
        stallRunnable = new Runnable() {
            @Override public void run() {
                if (mySession == session && state == State.BUFFERING && !userPaused) {
                    scheduleReconnect();
                }
            }
        };
        handler.postDelayed(stallRunnable, 25000);
    }
    private void cancelStallWatchdog() {
        if (stallRunnable != null) handler.removeCallbacks(stallRunnable);
        stallRunnable = null;
    }

    private void pausePlayback() {
        userPaused = true;
        cancelRetry(); cancelStallWatchdog();
        session++;
        if (player != null && (state == State.PLAYING || state == State.BUFFERING)) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        setState(State.PAUSED);
        updateNotification(); updateWidget();
    }

    private void toggle() {
        if (current == null) {
            Stations.Station last = StationStore.lastStation(this);
            if (last != null) startPlayback(last, true);
            return;
        }
        if (state == State.PLAYING || state == State.BUFFERING || state == State.RECONNECTING) {
            pausePlayback();
        } else {
            startPlayback(current, true);
        }
    }

    private void stopPlayback() {
        userPaused = true;
        cancelSleepTimer(); cancelRetry(); cancelStallWatchdog();
        session++;
        releasePlayer();
        if (focusRequest != null) audioManager.abandonAudioFocusRequest(focusRequest);
        nowTitle = "";
        setState(State.IDLE);
        stopForeground(true);
        updateWidget();
        stopSelf();
    }

    private void setSleepTimer(int minutes) {
        cancelSleepTimer();
        volume = 1f;
        if (player != null) player.setVolume(1f, 1f);
        sleepMinutes = minutes;
        if (minutes > 0) {
            final long totalMs = minutes * 60L * 1000L;
            final long fadeMs = Math.min(60000L, totalMs / 2);
            fadeRunnable = new Runnable() {
                @Override public void run() { fadeOut(fadeMs); }
            };
            handler.postDelayed(fadeRunnable, totalMs - fadeMs);
            sleepRunnable = new Runnable() {
                @Override public void run() { stopPlayback(); }
            };
            handler.postDelayed(sleepRunnable, totalMs);
        }
        notifyListener();
        updateNotification();
    }

    private void fadeOut(final long fadeMs) {
        final long stepMs = 1000;
        final int steps = (int) Math.max(1, fadeMs / stepMs);
        final int[] done = {0};
        Runnable step = new Runnable() {
            @Override public void run() {
                done[0]++;
                volume = Math.max(0f, 1f - (float) done[0] / steps);
                if (player != null) {
                    try { player.setVolume(volume, volume); } catch (Exception ignored) {}
                }
                if (done[0] < steps && sleepMinutes > 0) handler.postDelayed(this, stepMs);
            }
        };
        handler.post(step);
        fadeRunnable = step;
    }

    private void cancelSleepTimer() {
        if (sleepRunnable != null) handler.removeCallbacks(sleepRunnable);
        if (fadeRunnable != null) handler.removeCallbacks(fadeRunnable);
        sleepRunnable = null; fadeRunnable = null;
        sleepMinutes = 0;
    }

    /** قراءة عنوان البرنامج/الأغنية من بيانات ICY إن وفرتها المحطة، كل 45 ثانية. */
    private void startIcyPolling(final Stations.Station station, final int mySession) {
        new Thread(new Runnable() {
            @Override public void run() {
                while (mySession == session && state == State.PLAYING) {
                    String title = fetchIcyTitle(station.url);
                    if (mySession != session) return;
                    if (title != null && !title.equals(nowTitle)) {
                        nowTitle = title;
                        handler.post(new Runnable() {
                            @Override public void run() {
                                notifyListener(); updateNotification(); updateWidget();
                            }
                        });
                    }
                    try { Thread.sleep(45000); } catch (InterruptedException e) { return; }
                }
            }
        }).start();
    }

    private String fetchIcyTitle(String streamUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(streamUrl).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Icy-MetaData", "1");
            conn.setRequestProperty("User-Agent", "Lavf/58.76.100");
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200) return null;
            String metaint = conn.getHeaderField("icy-metaint");
            if (metaint == null) return "";
            int interval = Integer.parseInt(metaint.trim());
            if (interval <= 0 || interval > 1000000) return "";
            InputStream in = conn.getInputStream();
            long skipped = 0;
            byte[] buf = new byte[8192];
            while (skipped < interval) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, interval - skipped));
                if (n < 0) return null;
                skipped += n;
            }
            int lenByte = in.read();
            if (lenByte < 0) return null;
            int metaLen = lenByte * 16;
            if (metaLen == 0) return "";
            byte[] meta = new byte[metaLen];
            int read = 0;
            while (read < metaLen) {
                int n = in.read(meta, read, metaLen - read);
                if (n < 0) break;
                read += n;
            }
            String text = new String(meta, 0, read, "UTF-8");
            Matcher m = Pattern.compile("StreamTitle='([^']*)'").matcher(text);
            if (m.find()) {
                String t = m.group(1).trim();
                // تجاهل عناوين فارغة أو أسماء محطة عامة قصيرة جدًا
                return t.length() >= 2 ? t : "";
            }
            return "";
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.reset(); } catch (Exception ignored) {}
            player.release();
            player = null;
        }
    }

    private void setState(State s) {
        state = s;
        notifyListener();
    }

    private void notifyListener() {
        if (listener != null) listener.onStateChanged();
    }

    private PendingIntent serviceIntent(String action, int code) {
        Intent i = new Intent(this, RadioService.class).setAction(action);
        return PendingIntent.getService(this, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = current == null ? "راديو مصر" : current.name;
        String text;
        if (state == State.PLAYING) text = nowTitle.isEmpty() ? "يُذاع الآن" : nowTitle;
        else if (state == State.BUFFERING) text = "جارٍ التحميل…";
        else if (state == State.RECONNECTING) text = "انقطع الاتصال… جارٍ إعادة الاتصال (محاولة " + retryAttempt + ")";
        else if (state == State.PAUSED) text = "متوقف مؤقتًا";
        else if (state == State.ERROR) text = errorText;
        else text = "راديو مصر";
        if (sleepMinutes > 0) text += " • مؤقت النوم: " + sleepMinutes + " دقيقة";
        boolean playing = state == State.PLAYING || state == State.BUFFERING
                || state == State.RECONNECTING;
        return new Notification.Builder(this, "radio")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_previous, "السابقة", serviceIntent(ACTION_PREV, 3))
                .addAction(playing ? android.R.drawable.ic_media_pause
                                   : android.R.drawable.ic_media_play,
                        playing ? "إيقاف مؤقت" : "تشغيل", serviceIntent(ACTION_TOGGLE, 1))
                .addAction(android.R.drawable.ic_media_next, "التالية", serviceIntent(ACTION_NEXT, 4))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                        "إيقاف", serviceIntent(ACTION_STOP, 2))
                .build();
    }

    private void updateNotification() {
        if (state == State.IDLE) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(1, buildNotification());
    }

    private void updateWidget() {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(this);
            ComponentName comp = new ComponentName(this, RadioWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(comp);
            if (ids.length > 0) {
                Intent i = new Intent(this, RadioWidgetProvider.class)
                        .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
                sendBroadcast(i);
            }
        } catch (Exception ignored) {}
    }

    @Override public void onDestroy() {
        session++;
        releasePlayer();
        if (state != State.IDLE) setState(State.IDLE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
