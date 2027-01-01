package app.buddy.assistant;

import android.app.*;
import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.math.BigDecimal;
import java.net.*;
import org.json.JSONObject;

final class RouterCosts {
    static final ExecutorService worker = Executors.newSingleThreadExecutor();
    static final ExecutorService network=Executors.newSingleThreadExecutor();
    static final Semaphore slots=new Semaphore(128);
    static void online(Runnable r){network.execute(()->{try{r.run();}catch(Exception ignored){}});}
    static final Map<String,Task> runs = new ConcurrentHashMap<>();
    static class Task {
        final String chat, id = UUID.randomUUID().toString();
        final Set<String> services = ConcurrentHashMap.newKeySet();
        final boolean hidden;
        Task(String chat, boolean hidden){this.chat=chat;this.hidden=hidden;}
    }
    static void start(Sessions.Session s){
        Task parent = runs.get(s.parent);
        runs.putIfAbsent(s.id, parent!=null && !s.incognito ? parent : new Task(s.id,s.incognito));
    }
    static void end(Context c,Sessions.Session s){
        Task t=runs.remove(s.id);
        if(t==null || !t.chat.equals(s.id) || t.hidden)return;
        submit(()->{
            for(String service:t.services){
                prefs(c).edit().putString("last."+service+t.chat,t.id).apply();
                online(()->refresh(c,service,true));
            }
        });
    }
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("router.costs",0);}
    static void submit(Runnable r){worker.execute(()->{try{r.run();}catch(Exception ignored){}});}
    static SQLiteDatabase ledger;
    static SQLiteDatabase db(Context c){
        if(ledger==null){
            ledger=c.openOrCreateDatabase("routerUsage.db",0,null);
            ledger.execSQL("CREATE TABLE IF NOT EXISTS charges(g TEXT PRIMARY KEY,svc TEXT,chat TEXT,task TEXT,cost TEXT)");
        }
        return ledger;
    }
    static BigDecimal number(String s){
        try{return new BigDecimal(s.replace(',','.'));}catch(Exception e){return null;}
    }
    static class Meter {
        final Context app;
        final String service;
        final Task task;
        final ByteArrayOutputStream line=new ByteArrayOutputStream();
        String id="";
        BigDecimal cost;
        boolean overflow;
        Meter(Context c,String svc,String chat){
            app=c.getApplicationContext();service=svc;
            task=chat==null?null:runs.get(chat);
            if(task!=null && !task.hidden)task.services.add(svc);
        }
        void parse(){
            try{
                if(overflow||line.size()==0)return;
                String s=line.toString("UTF-8").trim();
                if(s.startsWith("data:"))s=s.substring(5).trim();
                if(!s.startsWith("{"))return;
                JSONObject o=new JSONObject(s);
                if(o.optJSONObject("response")!=null)o=o.getJSONObject("response");
                if(o.optJSONObject("message")!=null)o=o.getJSONObject("message");
                String g=o.optString("id","");
                if(g.startsWith("gen-") || id.isEmpty())id=g;

                JSONObject u=o.optJSONObject("usage");
                if(u!=null && !u.isNull("cost"))cost=number(u.optString("cost"));
            }catch(Exception ignored){}finally{line.reset();overflow=false;}
        }
        // Ownership passes to the serial worker. Never wait for a free buffer.
        byte[] pending;
        int filled;
        boolean dropped;
        void capture(byte[] b,int off,int n){
            if(task==null || task.hidden)return;
            while(n>0 && !dropped){
                if(pending==null){
                    if(!slots.tryAcquire()){dropped=true;return;}
                    pending=new byte[16384];
                }
                int count=Math.min(n,pending.length-filled);
                System.arraycopy(b,off,pending,filled,count);
                filled+=count;off+=count;n-=count;
                if(filled==pending.length)dispatch();
            }
        }
        void dispatch(){
            if(pending==null)return;
            final byte[] block=pending;
            final int size=filled;
            pending=null;filled=0;
            submit(()->{
                try{
                    int start=0;
                    for(int i=0;i<=size;i++){
                        if(i<size && block[i]!=10)continue;
                        if(line.size()+i-start>1048576)overflow=true;
                        if(!overflow)line.write(block,start,i-start);
                        if(i<size)parse();
                        start=i+1;
                    }
                }finally{slots.release();}
            });
        }
        InputStream observe(InputStream raw){
            return new FilterInputStream(raw){
                final byte[] one=new byte[1];
                public int read()throws IOException{
                    int b=in.read();
                    if(b>=0){one[0]=(byte)b;capture(one,0,1);}
                    return b;
                }
                public int read(byte[] b,int off,int len)throws IOException{
                    int n=in.read(b,off,len);
                    if(n>0)capture(b,off,n);
                    return n;
                }
            };
        }
        void finish(){
            if(task==null || task.hidden)return;
            dispatch();
            submit(()->{
                if(!dropped)parse();else cost=null;
                String g=id.isEmpty()?UUID.randomUUID().toString():id;
                SQLiteDatabase d=db(app);
                d.execSQL("INSERT OR IGNORE INTO charges VALUES(?,?,?,?,?)",new Object[]{
                    g,service,task.chat,task.id,null});
                if (cost == null && id.startsWith("gen-")) lookup(app, service, g, null);
                if(cost!=null)d.execSQL("UPDATE charges SET cost=? WHERE g=? AND cost IS NULL",new Object[]{cost.toPlainString(),g});
            });
        }
    }
    // Called on the ledger worker. Never send local placeholder IDs to OpenRouter.
    static void lookup(Context app, String service, String id, Runnable redraw) {
        if (!id.startsWith("gen-")) return;
        online(() -> {
            JSONObject data = get(app, service, "generation?id=" + UriEncode(id));
            BigDecimal exact = data == null ? null : number(data.optString("total_cost"));
            if (exact == null) return;
            submit(() -> {
                db(app).execSQL("UPDATE charges SET cost=? WHERE g=? AND svc=? AND cost IS NULL",
                        new Object[]{exact.toPlainString(), id, service});
                if (redraw != null) redraw.run();
            });
        });
    }

    // Only revisit missing charges in the open chat. Bound network work per sheet.
    static void retry(Context app, String service, String chat, Runnable redraw) {
        if (chat.isEmpty()) return;
        submit(() -> {
            String sql = "SELECT g FROM charges WHERE svc=? AND chat=? AND cost IS NULL "
                    + "AND g GLOB 'gen-*' ORDER BY rowid DESC LIMIT 5";
            try (Cursor rows = db(app).rawQuery(sql, new String[]{service, chat})) {
                while (rows.moveToNext()) lookup(app, service, rows.getString(0), redraw);
            }
        });
    }

    static String UriEncode(String id){return android.net.Uri.encode(id);}
    static String fetch(String url,String key)throws Exception{
        HttpURLConnection h=(HttpURLConnection)new URL(url).openConnection();
        h.setInstanceFollowRedirects(false);h.setConnectTimeout(5000);h.setReadTimeout(7000);
        if(key!=null)h.setRequestProperty("Authorization","Bearer "+key);
        try(BufferedReader r=new BufferedReader(new InputStreamReader(h.getInputStream(),"UTF-8"))){
            StringBuilder b=new StringBuilder();String line;
            while((line=r.readLine())!=null && b.length()<131072)b.append(line).append('\n');
            return b.toString();
        }finally{h.disconnect();}
    }
    static JSONObject get(Context c,String svc,String path){
        try{
            Providers.P p=Providers.find(svc);
            if(p==null||p.off||!Connections.isOpenRouter(p))return null;
            String k=Secrets.get(c,Providers.secretName(svc));
            if(k!=null&&!k.isEmpty())return new JSONObject(fetch("https://openrouter.ai/api/v1/"+path,k)).getJSONObject("data");
        }catch(Exception ignored){}
        return null;
    }
    static final String[] fields={"usage_daily","usage_monthly","balance","limit_remaining"};
    static void refresh(Context c,String svc,boolean force){
        SharedPreferences p=prefs(c);
        long now=System.currentTimeMillis();
        if(!force && now-p.getLong("at"+svc,0)<60000)return;
        JSONObject k=get(c,svc,"key"),a=get(c,svc,"credits");
        SharedPreferences.Editor e=p.edit().putLong("at"+svc,now);
        for(int i=0;i<4;i++){
            String f=fields[i];
            BigDecimal x=k==null?null:number(k.optString(f));
            if(i==2){
                x=null;
                if(a!=null){
                    BigDecimal total=number(a.optString("total_credits")),used=number(a.optString("total_usage"));
                    if(total!=null&&used!=null)x=total.subtract(used);
                }
            }

            e.putString(svc+f,x==null?null:x.toPlainString());
        }
        e.apply();
    }
    static String money(SharedPreferences p,BigDecimal x){
        if(x==null)return "—";
        return x.stripTrailingZeros().toPlainString()+" USD";
    }
    static class Sum{
        BigDecimal total;
        int missing;
        void add(String s){
            BigDecimal x=number(s);
            if(x==null)missing++;else total=total==null?x:total.add(x);
        }
        String show(Context context, SharedPreferences p) {
            String value = money(p, total);
            return missing == 0 ? value : value + " (" + context.getString(R.string.router_missing, missing) + ")";
        }
    }
    static int dp(Context c,int v){return Math.round(c.getResources().getDisplayMetrics().density*v);}
    static boolean available(){
        for(Providers.P p:Providers.all()) if(!p.off && Connections.isOpenRouter(p)) return true;
        return false;
    }
    static boolean append(Activity a,LinearLayout content,Sessions.Session s){
        boolean found=false;
        for(Providers.P provider:Providers.all()){
            if(provider.off || !Connections.isOpenRouter(provider))continue;
            found=true;
            section(a,content,s,provider.id,provider.name);
        }
        return found;
    }
    static void section(Activity a,LinearLayout content,Sessions.Session s,String svc,String name){
        String chat=s.incognito?"":s.id;
        LinearLayout header=Ui.row(a);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0,dp(a,10),0,0);
        TextView title=Ui.text(a,name,19,Ui.TEXT);
        title.setTypeface(null,android.graphics.Typeface.BOLD);
        header.addView(title,Ui.weight1());
        content.addView(header,Ui.full());
        LinearLayout card=Ui.sheetGroup(a,content,null,14);
        int[] labels={R.string.router_task,R.string.router_chat,R.string.router_today,R.string.router_month,R.string.router_balance,R.string.router_limit};
        TextView[] values=new TextView[6];
        for(int i=0;i<6;i++){
            LinearLayout row=Ui.row(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(a,14),dp(a,7),dp(a,14),dp(a,7));
            row.addView(Ui.text(a,a.getString(labels[i]),15,Ui.TEXT),Ui.weight1());
            values[i]=Ui.text(a,"…",15,Ui.MUTED);
            values[i].setMaxWidth(a.getResources().getDisplayMetrics().widthPixels/2);
            values[i].setGravity(Gravity.END);
            row.addView(values[i]);
            card.addView(row,Ui.full());
        }
        SharedPreferences cached=prefs(a);
        for(int i=0;i<4;i++)values[i+2].setText(money(cached,number(cached.getString(svc+fields[i],""))));
        Runnable show=()->{
            SharedPreferences p=prefs(a);
            String last=p.getString("last."+svc+chat,"-");
            Sum all=new Sum(),task=new Sum();
            try(Cursor r=db(a).rawQuery("SELECT task,cost FROM charges WHERE svc=? AND chat=?",new String[]{svc,chat})){
                while(r.moveToNext()){all.add(r.getString(1));if(last.equals(r.getString(0)))task.add(r.getString(1));}
            }
            {
                String[] result={task.show(a,p),all.show(a,p),null,null,null,null};
                for(int i=0;i<4;i++)result[i+2]=money(p,number(p.getString(svc+fields[i],"")));
                a.runOnUiThread(()->{
                    if(a.isDestroyed()||a.isFinishing())return;
                    for(int i=0;i<6;i++){
                        values[i].setText(result[i]);
                        values[i].setTextColor(result[i].startsWith("—")?Ui.MUTED:Ui.TEXT);
                    }
                });
            }
        };
        submit(show);
        Context app = a.getApplicationContext();
        online(() -> { refresh(app, svc, false); submit(show); });
        retry(app, svc, chat, show);
        if (!chat.isEmpty()) {
            for (long delay : new long[]{15000, 60000}) {
                card.postDelayed(() -> {
                    if (card.isAttachedToWindow() && !a.isDestroyed()) retry(app, svc, chat, show);
                }, delay);
            }
        }
    }
}
