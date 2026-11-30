package hr.hudbrowser.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import androidx.core.app.NotificationCompat;
import org.json.JSONObject;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class TimerForegroundService extends Service {
    public static final String CHANNEL_RUNNING = "voice_timer_running_v1";
    public static final String CHANNEL_ALARM = "voice_timer_alarm_v1";
    public static final int NOTIF_ID_RUNNING = 2001;
    public static final int NOTIF_ID_ALARM = 2002;

    public static final String ACTION_START = "hr.hudbrowser.app.ACTION_TIMER_START";
    public static final String ACTION_PAUSE = "hr.hudbrowser.app.ACTION_TIMER_PAUSE";
    public static final String ACTION_RESUME = "hr.hudbrowser.app.ACTION_TIMER_RESUME";
    public static final String ACTION_TOGGLE_PAUSE = "hr.hudbrowser.app.ACTION_TIMER_TOGGLE_PAUSE";
    public static final String ACTION_TOGGLE_MUTE = "hr.hudbrowser.app.ACTION_TIMER_TOGGLE_MUTE";
    public static final String ACTION_UPDATE_SETTINGS = "hr.hudbrowser.app.ACTION_TIMER_UPDATE_SETTINGS";
    public static final String ACTION_STOP = "hr.hudbrowser.app.ACTION_TIMER_STOP";

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_TOTAL_MS = "total_ms";
    public static final String EXTRA_CURRENT_MS = "current_ms";
    public static final String EXTRA_INTERVAL_SEC = "interval_sec";
    public static final String EXTRA_LANG = "lang";
    public static final String EXTRA_GENDER = "gender";
    public static final String EXTRA_MUTED = "muted";
    public static final String EXTRA_BG_VOICE = "bg_voice";

    public interface UiListener {
        void onServiceStateChanged(String stateJson);
        void onServiceTtsState(boolean speaking);
    }

    private static volatile WeakReference<UiListener> uiListenerRef = new WeakReference<>(null);

    public static volatile boolean sActive = false;
    public static volatile boolean sRunning = false;
    public static volatile boolean sFinished = false;
    public static volatile String sMode = "countdown";
    public static volatile long sTotalDurationMs = 5L * 60L * 1000L;
    public static volatile long sBaseValueMs = 5L * 60L * 1000L;
    public static volatile long sAnchorRealtimeMs = 0L;
    public static volatile int sAnnounceIntervalSec = 60;
    public static volatile String sVoiceLang = "hr";
    public static volatile String sVoiceGender = "female";
    public static volatile boolean sMuted = false;
    public static volatile boolean sBgVoiceEnabled = true;
    public static volatile boolean sAppInForeground = true;

    private int nextAnnounceSec = -1;
    private long lastNotifSecond = -1L;
    private String pendingSpeechText = null;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private PowerManager.WakeLock wakeLock;

    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasAudioFocus = false;

    private final Runnable abandonFocusSafetyRunnable = this::abandonSpeechAudioFocus;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!sRunning || !sActive) return;

            long now = SystemClock.elapsedRealtime();
            long delta = Math.max(0L, now - sAnchorRealtimeMs);

            if ("countdown".equals(sMode)) {
                long rem = sBaseValueMs - delta;
                if (rem <= 0L) {
                    sBaseValueMs = 0L;
                    sRunning = false;
                    sFinished = true;
                    nextAnnounceSec = -1;
                    if (shouldSpeakNow()) {
                        speakInternal(buildSpokenPhrase(0, true));
                    }
                    showFinishedNotification();
                    stopForegroundCompat();
                    notifyUi(false);
                    handler.postDelayed(() -> {
                        if (!sRunning) releaseWakeLock();
                    }, 4500L);
                    return;
                }

                if (nextAnnounceSec > 0 && rem <= (nextAnnounceSec * 1000L) + 150L) {
                    int spokenMark = nextAnnounceSec;
                    int curSec = (int) Math.ceil(rem / 1000.0);
                    while (nextAnnounceSec > 0 && (nextAnnounceSec >= spokenMark || nextAnnounceSec >= curSec)) {
                        nextAnnounceSec -= sAnnounceIntervalSec;
                    }
                    if (shouldSpeakNow()) {
                        speakInternal(buildSpokenPhrase(spokenMark, false));
                    }
                }

                int remSec = (int) Math.ceil(rem / 1000.0);
                if (remSec != lastNotifSecond) {
                    lastNotifSecond = remSec;
                    updateRunningNotification();
                }
            } else {
                long el = sBaseValueMs + delta;
                int elSec = (int) (el / 1000L);
                if (nextAnnounceSec > 0 && el >= (nextAnnounceSec * 1000L)) {
                    int spokenMark = nextAnnounceSec;
                    while (nextAnnounceSec <= elSec) {
                        nextAnnounceSec += sAnnounceIntervalSec;
                    }
                    if (shouldSpeakNow()) {
                        speakInternal(buildSpokenPhrase(spokenMark, false));
                    }
                }
                if (elSec != lastNotifSecond) {
                    lastNotifSecond = elSec;
                    updateRunningNotification();
                }
            }

            handler.postDelayed(this, 200L);
        }
    };

    private boolean shouldSpeakNow() {
        return !sMuted && (sAppInForeground || sBgVoiceEnabled);
    }

    private void computeNextAnnounceSec() {
        if (sAnnounceIntervalSec <= 0) {
            nextAnnounceSec = -1;
            return;
        }
        if ("countdown".equals(sMode)) {
            long liveRem = getLiveRemainingMs();
            int curSec = (int) Math.ceil(liveRem / 1000.0);
            if (curSec <= 1) {
                nextAnnounceSec = -1;
            } else {
                int mark = ((curSec - 1) / sAnnounceIntervalSec) * sAnnounceIntervalSec;
                nextAnnounceSec = mark > 0 ? mark : -1;
            }
        } else {
            long liveEl = getLiveElapsedMs();
            int curSec = (int) (liveEl / 1000L);
            nextAnnounceSec = ((curSec / sAnnounceIntervalSec) + 1) * sAnnounceIntervalSec;
        }
    }

    public static void setUiListener(UiListener listener) {
        uiListenerRef = new WeakReference<>(listener);
    }

    public static long getLiveRemainingMs() {
        if (!"countdown".equals(sMode)) return 0L;
        if (!sRunning) return Math.max(0L, sBaseValueMs);
        long delta = Math.max(0L, SystemClock.elapsedRealtime() - sAnchorRealtimeMs);
        return Math.max(0L, sBaseValueMs - delta);
    }

    public static long getLiveElapsedMs() {
        if ("countdown".equals(sMode)) return 0L;
        if (!sRunning) return Math.max(0L, sBaseValueMs);
        long delta = Math.max(0L, SystemClock.elapsedRealtime() - sAnchorRealtimeMs);
        return Math.max(0L, sBaseValueMs + delta);
    }

    public static String buildStateJson(boolean stoppedByNotification) {
        try {
            JSONObject o = new JSONObject();
            o.put("active", sActive);
            o.put("running", sRunning);
            o.put("finished", sFinished);
            o.put("mode", sMode);
            o.put("totalDurationMs", sTotalDurationMs);
            o.put("remainingMs", getLiveRemainingMs());
            o.put("elapsedMs", getLiveElapsedMs());
            o.put("announceIntervalSec", sAnnounceIntervalSec);
            o.put("voiceLang", sVoiceLang);
            o.put("voiceGender", sVoiceGender);
            o.put("muted", sMuted);
            o.put("bgVoiceEnabled", sBgVoiceEnabled);
            o.put("stoppedByNotification", stoppedByNotification);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    public static AudioAttributes buildSpeechAudioAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    private void initTtsEngine() {
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
        }
        ttsReady = false;
        tts = new TextToSpeech(getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                ttsReady = true;
                try {
                    tts.setAudioAttributes(buildSpeechAudioAttributes());
                } catch (Exception ignored) {}
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                        notifyTts(true);
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        notifyTts(false);
                        handler.post(TimerForegroundService.this::abandonSpeechAudioFocus);
                    }

                    @Override
                    public void onError(String utteranceId) {
                        notifyTts(false);
                        handler.post(TimerForegroundService.this::abandonSpeechAudioFocus);
                    }

                    @Override
                    public void onError(String utteranceId, int errorCode) {
                        notifyTts(false);
                        handler.post(TimerForegroundService.this::abandonSpeechAudioFocus);
                    }
                });

                if (pendingSpeechText != null) {
                    final String toSpeak = pendingSpeechText;
                    pendingSpeechText = null;
                    handler.post(() -> speakInternal(toSpeak));
                }
            }
        });
    }

    private void requestSpeechAudioFocus() {
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) return;

            handler.removeCallbacks(abandonFocusSafetyRunnable);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest == null) {
                    audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(buildSpeechAudioAttributes())
                            .setWillPauseWhenDucked(false)
                            .setOnAudioFocusChangeListener(focusChange -> {})
                            .build();
                }
                int res = audioManager.requestAudioFocus(audioFocusRequest);
                hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            } else {
                @SuppressWarnings("deprecation")
                int res = audioManager.requestAudioFocus(
                        focusChange -> {},
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                );
                hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            }
            handler.postDelayed(abandonFocusSafetyRunnable, 7000L);
        } catch (Exception ignored) {}
    }

    private void abandonSpeechAudioFocus() {
        try {
            handler.removeCallbacks(abandonFocusSafetyRunnable);
            if (!hasAudioFocus || audioManager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else {
                @SuppressWarnings("deprecation")
                int ignored = audioManager.abandonAudioFocus(null);
            }
            hasAudioFocus = false;
        } catch (Exception ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        createNotificationChannels();
        initTtsEngine();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            if (sActive) {
                startForegroundWithNotif(buildRunningNotification());
            } else {
                stopSelf();
            }
            return START_STICKY;
        }

        String action = intent.getAction();
        if (ACTION_START.equals(action)) {
            String m = intent.getStringExtra(EXTRA_MODE);
            sMode = "stopwatch".equals(m) ? "stopwatch" : "countdown";
            sTotalDurationMs = Math.max(0L, intent.getLongExtra(EXTRA_TOTAL_MS, sTotalDurationMs));
            sBaseValueMs = Math.max(0L, intent.getLongExtra(EXTRA_CURRENT_MS, sTotalDurationMs));
            sAnnounceIntervalSec = Math.max(5, intent.getIntExtra(EXTRA_INTERVAL_SEC, sAnnounceIntervalSec));
            String lg = intent.getStringExtra(EXTRA_LANG);
            if ("hr".equals(lg) || "en".equals(lg)) sVoiceLang = lg;
            String gd = intent.getStringExtra(EXTRA_GENDER);
            if ("male".equals(gd) || "female".equals(gd)) sVoiceGender = gd;
            sMuted = intent.getBooleanExtra(EXTRA_MUTED, sMuted);
            sBgVoiceEnabled = intent.getBooleanExtra(EXTRA_BG_VOICE, sBgVoiceEnabled);

            cancelAlarmNotification();
            sActive = true;
            sRunning = true;
            sFinished = false;
            sAnchorRealtimeMs = SystemClock.elapsedRealtime();
            lastNotifSecond = -1L;
            computeNextAnnounceSec();

            acquireWakeLock();
            startForegroundWithNotif(buildRunningNotification());
            handler.removeCallbacks(tickRunnable);
            handler.post(tickRunnable);
            notifyUi(false);

        } else if (ACTION_PAUSE.equals(action)) {
            pauseInternal();

        } else if (ACTION_RESUME.equals(action)) {
            resumeInternal();

        } else if (ACTION_TOGGLE_PAUSE.equals(action)) {
            if (sRunning) pauseInternal();
            else resumeInternal();

        } else if (ACTION_TOGGLE_MUTE.equals(action)) {
            sMuted = !sMuted;
            if (sMuted) {
                pendingSpeechText = null;
                if (tts != null) tts.stop();
                abandonSpeechAudioFocus();
                notifyTts(false);
            }
            if (sActive) {
                updateRunningNotification();
            }
            notifyUi(false);

        } else if (ACTION_UPDATE_SETTINGS.equals(action)) {
            int iv = intent.getIntExtra(EXTRA_INTERVAL_SEC, sAnnounceIntervalSec);
            if (iv > 0) {
                sAnnounceIntervalSec = iv;
                if (sActive) computeNextAnnounceSec();
            }
            String lg = intent.getStringExtra(EXTRA_LANG);
            if ("hr".equals(lg) || "en".equals(lg)) sVoiceLang = lg;
            String gd = intent.getStringExtra(EXTRA_GENDER);
            if ("male".equals(gd) || "female".equals(gd)) sVoiceGender = gd;
            if (intent.hasExtra(EXTRA_MUTED)) {
                sMuted = intent.getBooleanExtra(EXTRA_MUTED, sMuted);
                if (sMuted) {
                    pendingSpeechText = null;
                    if (tts != null) tts.stop();
                    abandonSpeechAudioFocus();
                    notifyTts(false);
                }
            }
            if (intent.hasExtra(EXTRA_BG_VOICE)) {
                sBgVoiceEnabled = intent.getBooleanExtra(EXTRA_BG_VOICE, sBgVoiceEnabled);
            }
            if (sActive) {
                updateRunningNotification();
            }

        } else if (ACTION_STOP.equals(action)) {
            boolean fromNotif = intent.getBooleanExtra("from_notif", false);
            handler.removeCallbacks(tickRunnable);
            pendingSpeechText = null;
            if (tts != null) tts.stop();
            abandonSpeechAudioFocus();
            notifyTts(false);
            releaseWakeLock();
            sActive = false;
            sRunning = false;
            sFinished = false;
            nextAnnounceSec = -1;
            lastNotifSecond = -1L;
            cancelAlarmNotification();
            stopForegroundCompat();
            notifyUi(fromNotif);
            stopSelf();
        }

        return START_STICKY;
    }

    private void pauseInternal() {
        if (!sActive || !sRunning) return;
        if ("countdown".equals(sMode)) {
            sBaseValueMs = getLiveRemainingMs();
        } else {
            sBaseValueMs = getLiveElapsedMs();
        }
        sRunning = false;
        handler.removeCallbacks(tickRunnable);
        pendingSpeechText = null;
        if (tts != null) {
            tts.stop();
            notifyTts(false);
        }
        abandonSpeechAudioFocus();
        releaseWakeLock();
        updateRunningNotification();
        notifyUi(false);
    }

    private void resumeInternal() {
        if (!sActive || sRunning || sFinished) return;
        if ("countdown".equals(sMode) && sBaseValueMs <= 0L) return;
        sRunning = true;
        sAnchorRealtimeMs = SystemClock.elapsedRealtime();
        lastNotifSecond = -1L;
        computeNextAnnounceSec();
        acquireWakeLock();
        startForegroundWithNotif(buildRunningNotification());
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
        notifyUi(false);
    }

    private void startForegroundWithNotif(Notification notif) {
        if (Build.VERSION.SDK_INT >= 34) {
            int fgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    | ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            startForeground(NOTIF_ID_RUNNING, notif, fgsTypes);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID_RUNNING, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID_RUNNING, notif);
        }
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WebBrowser:BgTimerLock");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(4L * 60L * 60L * 1000L);
            }
        } catch (Exception ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {}
    }

    private void notifyUi(boolean stoppedByNotification) {
        UiListener l = uiListenerRef.get();
        if (l != null) {
            l.onServiceStateChanged(buildStateJson(stoppedByNotification));
        }
    }

    private void notifyTts(boolean speaking) {
        UiListener l = uiListenerRef.get();
        if (l != null) {
            l.onServiceTtsState(speaking);
        }
    }

    private String formatClock(long ms) {
        long safe = Math.max(0L, ms);
        long totalSec = "countdown".equals(sMode) ? ((safe + 999L) / 1000L) : (safe / 1000L);
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    private Notification buildRunningNotification() {
        Intent openInt = new Intent(this, MainActivity.class);
        openInt.setAction("hr.hudbrowser.app.OPEN_TIMER");
        openInt.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openInt, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        PendingIntent pauseResumePi = PendingIntent.getService(
                this, 1,
                new Intent(this, TimerForegroundService.class).setAction(ACTION_TOGGLE_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        PendingIntent mutePi = PendingIntent.getService(
                this, 2,
                new Intent(this, TimerForegroundService.class).setAction(ACTION_TOGGLE_MUTE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        PendingIntent stopPi = PendingIntent.getService(
                this, 3,
                new Intent(this, TimerForegroundService.class).setAction(ACTION_STOP).putExtra("from_notif", true),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        boolean isCountdown = "countdown".equals(sMode);
        long liveMs = isCountdown ? getLiveRemainingMs() : getLiveElapsedMs();
        String title = (isCountdown ? "Voice Timer • Countdown" : "Voice Timer • Stopwatch")
                + (sMuted ? " (Muted)" : "");

        String voiceNote = sMuted ? " • Voice muted" : (sBgVoiceEnabled ? " • BG Voice ON" : " • BG Voice OFF");
        String body;
        if (!sRunning) {
            body = "Paused • " + formatClock(liveMs);
        } else {
            body = (isCountdown ? "Remaining: " : "Elapsed: ") + formatClock(liveMs) + voiceNote;
        }

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_RUNNING)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(sRunning)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
                .addAction(0, sRunning ? "Pause" : "Resume", pauseResumePi)
                .addAction(0, sMuted ? "Unmute" : "Mute", mutePi)
                .addAction(0, "Stop", stopPi);

        if (sRunning) {
            long nowWall = System.currentTimeMillis();
            b.setUsesChronometer(true);
            b.setShowWhen(true);
            if (isCountdown) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    b.setChronometerCountDown(true);
                }
                b.setWhen(nowWall + liveMs);
            } else {
                b.setWhen(nowWall - liveMs);
            }
        } else {
            b.setUsesChronometer(false);
            b.setShowWhen(false);
        }

        return b.build();
    }

    private void updateRunningNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID_RUNNING, buildRunningNotification());
        }
    }

    private void showFinishedNotification() {
        Intent openInt = new Intent(this, MainActivity.class);
        openInt.setAction("hr.hudbrowser.app.OPEN_TIMER");
        openInt.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 10, openInt, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String doneMsg = "hr".equals(sVoiceLang) ? "Vrijeme je isteklo!" : "Time is up!";
        Notification notif = new NotificationCompat.Builder(this, CHANNEL_ALARM)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Voice Timer")
                .setContentText(doneMsg)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(openPi)
                .build();

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID_ALARM, notif);
        }
    }

    private void cancelAlarmNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIF_ID_ALARM);
        }
    }

    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;

            NotificationChannel chRun = new NotificationChannel(
                    CHANNEL_RUNNING,
                    "Active Timer Countdown",
                    NotificationManager.IMPORTANCE_LOW
            );
            chRun.setDescription("Live timer countdown and quick controls");
            chRun.setSound(null, null);
            chRun.enableVibration(false);
            chRun.setShowBadge(false);
            nm.createNotificationChannel(chRun);

            NotificationChannel chAlarm = new NotificationChannel(
                    CHANNEL_ALARM,
                    "Timer Finished",
                    NotificationManager.IMPORTANCE_HIGH
            );
            chAlarm.setDescription("Notification when countdown reaches 00:00");
            nm.createNotificationChannel(chAlarm);
        }
    }

    private String buildSpokenPhrase(int secondsVal, boolean isFinal) {
        if (isFinal) {
            return "hr".equals(sVoiceLang) ? "Vrijeme je isteklo!" : "Time is up!";
        }
        int mins = secondsVal / 60;
        int secs = secondsVal % 60;
        if ("hr".equals(sVoiceLang)) {
            if (mins > 0 && secs > 0) return mins + " minuta i " + secs + " sekundi";
            if (mins > 0) return mins == 1 ? "1 minuta" : (mins + " minuta");
            return secs + " sekundi";
        } else {
            if (mins > 0 && secs > 0) return mins + " minutes and " + secs + " seconds";
            if (mins > 0) return mins == 1 ? "1 minute" : (mins + " minutes");
            return secs + " seconds";
        }
    }

    private void speakInternal(String text) {
        if (sMuted || text == null || text.isEmpty()) return;
        if (tts == null || !ttsReady) {
            pendingSpeechText = text;
            if (tts == null) initTtsEngine();
            return;
        }
        try {
            requestSpeechAudioFocus();
            String langTag = "hr".equals(sVoiceLang) ? "hr-HR" : "en-US";
            boolean wantMale = "male".equalsIgnoreCase(sVoiceGender);
            float fallbackPitch = wantMale ? 0.68f : 1.12f;

            Locale locale = Locale.forLanguageTag(langTag);
            tts.setLanguage(locale);
            boolean exactMatch = selectVoiceForGender(tts, locale, sVoiceGender);

            if (wantMale) {
                tts.setPitch(exactMatch ? 1.0f : fallbackPitch);
                tts.setSpeechRate(exactMatch ? 1.0f : 0.95f);
            } else {
                tts.setPitch(exactMatch ? 1.0f : fallbackPitch);
                tts.setSpeechRate(1.0f);
            }

            Bundle params = new Bundle();
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);

            int rc = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "vt_bg_" + System.currentTimeMillis());
            if (rc == TextToSpeech.ERROR) {
                pendingSpeechText = text;
                initTtsEngine();
            }
        } catch (Exception ignored) {}
    }

    public static boolean selectVoiceForGender(TextToSpeech engine, Locale locale, String gender) {
        try {
            Set<Voice> voices = engine.getVoices();
            if (voices == null || voices.isEmpty()) return false;

            String targetLang = locale.getLanguage().toLowerCase(Locale.ROOT);
            String targetCountry = locale.getCountry().toLowerCase(Locale.ROOT);
            boolean wantMale = "male".equalsIgnoreCase(gender);

            List<Voice> matching = new ArrayList<>();
            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                if (v.getLocale().getLanguage().equalsIgnoreCase(targetLang)) {
                    matching.add(v);
                }
            }
            if (matching.isEmpty()) return false;

            Collections.sort(matching, (a, b) -> {
                boolean aCountry = a.getLocale().getCountry().equalsIgnoreCase(targetCountry);
                boolean bCountry = b.getLocale().getCountry().equalsIgnoreCase(targetCountry);
                if (aCountry != bCountry) return aCountry ? -1 : 1;
                boolean aNet = a.isNetworkConnectionRequired();
                boolean bNet = b.isNetworkConnectionRequired();
                if (aNet != bNet) return aNet ? 1 : -1;
                return a.getName().compareToIgnoreCase(b.getName());
            });

            String[] femaleTokens = new String[] {
                "female", "woman", "-iob-", "-sfg-", "-tpf-", "-tpc-",
                "-gba-", "-gbc-", "-gbg-", "-hra-", "-hrc-", "-hrd-", "-f-", "_f_",
                "samantha", "victoria", "zira", "karen", "ivana", "lana", "petra", "gabrijela"
            };
            String[] maleTokens = new String[] {
                "male", "man", "-iom-", "-iol-", "-tpd-",
                "-gbb-", "-gbd-", "-rjs-", "-hrb-", "-m-", "_m_",
                "david", "mark", "daniel", "alex", "ivan", "marko", "srecko"
            };

            for (Voice v : matching) {
                String n = v.getName().toLowerCase(Locale.ROOT);
                boolean isFemale = containsAny(n, femaleTokens);
                boolean isMale = !isFemale && containsAny(n, maleTokens);
                if (wantMale && isMale) {
                    engine.setVoice(v);
                    return true;
                }
                if (!wantMale && isFemale) {
                    engine.setVoice(v);
                    return true;
                }
            }

            if (matching.size() > 1) {
                if (!wantMale) {
                    for (Voice v : matching) {
                        String n = v.getName().toLowerCase(Locale.ROOT);
                        if (!containsAny(n, maleTokens)) {
                            engine.setVoice(v);
                            return true;
                        }
                    }
                } else {
                    Voice defVoice = engine.getDefaultVoice();
                    for (Voice v : matching) {
                        String n = v.getName().toLowerCase(Locale.ROOT);
                        if (defVoice != null && v.getName().equals(defVoice.getName())) continue;
                        if (containsAny(n, femaleTokens)) continue;
                        engine.setVoice(v);
                        return false;
                    }
                }
            }

            engine.setVoice(matching.get(0));
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean containsAny(String str, String[] tokens) {
        for (String t : tokens) {
            if (str.contains(t)) return true;
        }
        return false;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tickRunnable);
        abandonSpeechAudioFocus();
        releaseWakeLock();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
