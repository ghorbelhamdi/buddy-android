package app.buddy.assistant;

import android.app.*;
import android.app.job.*;
import android.content.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.text.DateFormat;

public final class Maintenance extends JobService {
    // Only the daily job can clear caches. The shorter interval samples usage for alerts.
    static final int ID=44301, SAMPLE=44302;
    static final String CHANNEL="storage_alert";
    static final AtomicBoolean cleaning = new AtomicBoolean();
    private volatile JobParameters current;
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("storage_maintenance",0); }
    static boolean enabled(Context c) { return prefs(c).getBoolean("enabled",false); }

    static boolean schedule(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        for (int id:new int[]{ID,SAMPLE}) {
            if (jobs.getPendingJob(id)!=null) continue;
            JobInfo.Builder job=new JobInfo.Builder(id,new ComponentName(c,Maintenance.class))
                .setPeriodic(id==ID ? StoragePlan.DAY : StoragePlan.DAY/8)
                .setPersisted(true).setRequiresBatteryNotLow(true);
            if (jobs.schedule(job.build())!=JobScheduler.RESULT_SUCCESS) return false;
        }
        return true;
    }
    static boolean set(Context c, boolean on) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        try {
            if (on && !schedule(c)) {
                jobs.cancel(ID);
                jobs.cancel(SAMPLE);
                return false;
            }
            SharedPreferences.Editor e=prefs(c).edit().putBoolean("enabled",on);
            if (!on) e.remove("series").remove("growthSent").remove("limitSent").remove("lastRead");
            e.apply();
            if (!on) {
                for (int id:new int[]{ID,SAMPLE}) jobs.cancel(id);
                for (int id:new int[]{ID,SAMPLE,SAMPLE+1}) c.getSystemService(NotificationManager.class).cancel(id);
            }
            return true;
        } catch (RuntimeException ex) { return false; }
    }

    static void status(StorageActivity a,android.widget.LinearLayout box) {
        SharedPreferences p=prefs(a);
        NotificationManager m=a.getSystemService(NotificationManager.class);
        NotificationChannel channel=m.getNotificationChannel(CHANNEL);
        String msg=p.getString("lastRead","");

        if (!m.areNotificationsEnabled() || channel!=null && channel.getImportance()==NotificationManager.IMPORTANCE_NONE)
            msg+="\n"+a.getString(R.string.maint_blocked);
        if (!msg.isEmpty()) box.addView(Ui.text(a,msg.trim(),13,Ui.TEXT),Ui.full());
    }

    public boolean onStartJob(JobParameters p) {
        if ((p.getJobId()!=ID && p.getJobId()!=SAMPLE) || !enabled(this)) return false;
        if (current != null || cleaning.get()) {
            getMainExecutor().execute(() -> jobFinished(p, true));
            return true;
        }
        current=p;
        boolean clean=p.getJobId()==ID;
        if (clean) cleaning.set(true);
        new Thread(()->{
            boolean retry=false;
            try {
                if (clean && Linux.installed(this)) clean(p);
                if (current != p || !enabled(this)) return;
                if (clean || prefs(this).getBoolean("growth",true) || prefs(this).getInt("limit",0)>0) {
                    long total=Storage.total(this);
                    if (total < 0) return;
                    if (current==p && enabled(this)) measure(total);
                }
            } catch (Exception ex) {
                retry=true;
                if (clean && current==p && enabled(this)) history(getString(ex instanceof Deferred ? R.string.maint_defer : R.string.maint_err));
            } finally {
                boolean later=retry;
                getMainExecutor().execute(()->{
                    if (clean) cleaning.set(false);
                    if (current==p) { current=null; jobFinished(p,later); }
                });
            }
        },"BuddyMaintenance").start();
        return true;
    }
    public boolean onStopJob(JobParameters p) {
        if (current==p) current=null;
        return enabled(this);
    }
    static final class Deferred extends java.io.IOException {}
    private boolean installing() {
        for (Account account : Account.ALL) if (account.updating) return true;
        return !getPackageManager().getPackageInstaller().getMySessions().isEmpty();
    }
    void guard(JobParameters p) throws Deferred {
        if (current!=p || !enabled(this) || StorageActivity.clearing || WarmUp.running() || installing()
                || Storage.busyNow(this,true) || current!=p || !enabled(this)) throw new Deferred();
    }
    void clean(JobParameters p) throws Exception {
        CachePolicy task=new CachePolicy(Linux.root(this).toPath(),()->guard(p));
        guard(p);
        task.clean(java.nio.file.Files::delete);
        guard(p);
        history(getString(R.string.maint_saved,StorageActivity.size(this,task.freed)));
        if (prefs(this).getBoolean("left",true) && CachePolicy.warn(task.bytes))
            alert(ID,getString(R.string.maint_left,StorageActivity.size(this,task.bytes)));
        else getSystemService(NotificationManager.class).cancel(ID);
    }
    void history(String text) {
        SharedPreferences p=prefs(this);
        String[] old=p.getString("history","").split("\n");
        String row=DateFormat.getDateTimeInstance(3,3).format(new Date())+" · "+text;
        for(int i=0;i<Math.min(6,old.length);i++) if(!old[i].isEmpty()) row+="\n"+old[i];
        p.edit().putString("history",row).apply();
    }
    void measure(long total) {
        SharedPreferences p=prefs(this);
        long now=System.currentTimeMillis();
        StoragePlan.Reading r=StoragePlan.read(p.getString("series",""),now,total);
        String size=StorageActivity.size(this,total);
        String delta=StorageActivity.size(this,Math.abs(r.change));
        String duration=android.text.format.DateUtils.formatElapsedTime(r.elapsed/1000);
        String row=getString(R.string.maint_read)+" · "+DateFormat.getDateTimeInstance(3,3).format(new Date(now))+" · "+size;
        if (r.elapsed>0) row+="\n"+(r.change<0?"−":"+")+delta+" / "+duration;
        if (r.gap) row+="\n"+getString(R.string.maint_gap);
        boolean growth=p.getBoolean("growth",true) && r.growth;
        int limit=p.getInt("limit",0);
        boolean high=CachePolicy.over(total,limit);
        boolean g=growth && (p.getBoolean("growthSent",false) || alert(SAMPLE,getString(R.string.maint_grew,delta,duration)));
        boolean h=high && (p.getInt("limitSent",0)==limit || alert(SAMPLE+1,getString(R.string.maint_alert,size,limit)));
        p.edit().putString("series",r.series).putString("lastRead",row)
                .putBoolean("growthSent",g).putInt("limitSent",h?limit:0).apply();
    }
    boolean alert(int id,String message) {
        NotificationManager m=getSystemService(NotificationManager.class);
        String title=getString(R.string.maint_title);
        m.createNotificationChannel(new NotificationChannel(CHANNEL,title,NotificationManager.IMPORTANCE_DEFAULT));
        if (!enabled(this) || !m.areNotificationsEnabled() || m.getNotificationChannel(CHANNEL).getImportance()==0) return false;
        m.notify(id,new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message))
            .setContentIntent(PendingIntent.getActivity(this,ID,new Intent(this,StorageActivity.class),PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).setOnlyAlertOnce(true).build());
        return true;
    }
}
