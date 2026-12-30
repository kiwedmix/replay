package io.github.kiwedmix.replay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Keeps an explicitly started, in-flight generation alive while Replay is minimized.
 * Main-thread leases are deliberately process-local: never persist an API request
 * or restart it after process death. No story text, keys, or IDs leave the Activity.
 */
public final class GenerationService extends Service {
    private static final String CHANNEL="replay_generation";
    private static final String LEASE="lease";
    private static final int NOTICE=0x524550;
    static final long MAX_KEEP_ALIVE_MS=15*60*1000L;
    private static long nextLease, activeLease;
    private static GenerationService running;
    private long ownedLease;
    private int startId;
    private PowerManager.WakeLock wakeLock;
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable expire=()->end(ownedLease);

    /** Called only by the visible Activity in response to a user action. */
    static long begin(Context context) {
        if(activeLease!=0)return 0;
        long token=++nextLease;
        activeLease=token;
        try {
            context.startForegroundService(new Intent(context,GenerationService.class).putExtra(LEASE,token));
            return token;
        }catch(RuntimeException refused){
            activeLease=0;
            return 0;
        }
    }

    /** Completion, failure, or Activity destruction. Ignore stale releases. */
    static void end(long token) {
        if(token==0 || activeLease!=token)return;
        activeLease=0;
        if(running!=null&&running.ownedLease==token)running.stopOwned();
        // If Android has not delivered onStartCommand yet, it will promote and
        // immediately stop the obsolete start, avoiding a foreground-start ANR.
    }

    static boolean active(long token) { return token!=0&&activeLease==token; }

    @Override public int onStartCommand(Intent intent,int flags,int id) {
        long token=intent==null?0:intent.getLongExtra(LEASE,0);
        startId=id;
        String locale=ReplayLocale.normalize(getSharedPreferences("replay",MODE_PRIVATE).getString("ui.language","ru"));
        String message=ReplayLocale.tr(locale,"Генерация ответа…");
        NotificationManager notifications=getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL, message,NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        notifications.createNotificationChannel(channel);
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notice=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.replay_generation_notice)
                .setContentTitle("Replay").setContentText(message)
                .setVisibility(Notification.VISIBILITY_SECRET).setOnlyAlertOnce(true)
                .setContentIntent(tap).setOngoing(true).setProgress(0,0,true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE).build();
        try {
            startForeground(NOTICE,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        }catch(RuntimeException refused){
            if(active(token))activeLease=0;
            stopSelfResult(id);
            return START_NOT_STICKY;
        }
        // Never restart a network operation from this Service. A stale queued
        // start (e.g. a very fast model reply) must not leave a notification.
        if(!active(token)){
            if(activeLease==0){stopForeground(STOP_FOREGROUND_REMOVE);stopSelfResult(id);}
            return START_NOT_STICKY;
        }
        running=this;
        releaseWakeLock();
        ownedLease=token;
        PowerManager power=getSystemService(PowerManager.class);
        if(power!=null){
            try{
                wakeLock=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Replay:Generation");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(MAX_KEEP_ALIVE_MS);
            }catch(RuntimeException unavailable){releaseWakeLock();}
        }
        timer.removeCallbacks(expire);
        timer.postDelayed(expire,MAX_KEEP_ALIVE_MS);
        return START_NOT_STICKY;
    }

    private void stopOwned(){
        timer.removeCallbacks(expire);
        releaseWakeLock();
        ownedLease=0;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelfResult(startId);
    }
    private void releaseWakeLock(){
        if(wakeLock!=null){
            if(wakeLock.isHeld())wakeLock.release();
            wakeLock=null;
        }
    }
    @Override public void onDestroy(){
        timer.removeCallbacks(expire);
        releaseWakeLock();
        if(active(ownedLease))activeLease=0;
        ownedLease=0;
        if(running==this)running=null;
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
