package com.shida.bmsgateway;
import android.app.*;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.os.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class GatewayService extends Service {
    public static final String ACTION_READ_NOW="com.shida.bmsgateway.READ_NOW";
    static final long INTERVAL_MS=30*60*1000L;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private volatile boolean running=false, busy=false;
    public static volatile String statusText="未啟動";
    public static final StringBuilder logBuf=new StringBuilder();

    public static synchronized void addLog(String s){
        String t=new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date());
        logBuf.append(t).append(" ").append(s).append("\n");
        if(logBuf.length()>30000) logBuf.delete(0,logBuf.length()-30000);
    }
    void log(String s){ addLog(s); }

    @Override public IBinder onBind(Intent i){ return null; }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        startForeground(1,notification("電池閘道運作中"));
        if(!running){ running=true; log("服務啟動，每 30 分鐘讀一次"); schedule(2000); }
        else if(intent!=null && ACTION_READ_NOW.equals(intent.getAction())) schedule(0);
        return START_STICKY;
    }
    void schedule(long delay){
        handler.removeCallbacks(task);
        handler.postDelayed(task,delay);
    }
    final Runnable task=new Runnable(){ public void run(){
        new Thread(new Runnable(){ public void run(){
            cycle();
            handler.post(new Runnable(){ public void run(){ schedule(INTERVAL_MS); }});
        }}).start();
    }};
    synchronized void cycle(){
        if(busy){ log("上一輪還在跑，跳過"); return; }
        busy=true;
        try{
            log("=== 開始讀取 ===");
            DalyReader reader=new DalyReader(this,new DalyReader.Logger(){
                public void log(String s){ GatewayService.this.log(s); }});
            List<BluetoothDevice> devs=reader.scan();
            if(devs.isEmpty()){ statusText="掃不到 BMS（確認藍牙開、電池在附近、SMART BMS 已關閉）"; log(statusText); return; }
            if(devs.size()>3) log("掃到超過 3 顆，取 MAC 排序前 3 顆");
            List<DalyReader.Reading> readings=new ArrayList<>();
            for(int i=0;i<Math.min(3,devs.size());i++){
                DalyReader.Reading r=reader.read(devs.get(i));
                readings.add(r);
                if(r.ok) log("電池"+(i+1)+" "+r.name+" ["+r.protocol+"] "+r.voltage+"V 壓差"+r.diffMv+"mV SOC"+r.soc+"% 電流"+r.current+"A");
                else log("電池"+(i+1)+" "+r.name+" 失敗: "+r.error);
                Thread.sleep(1000);
            }
            String commit=Uploader.upload(this,readings,new Uploader.Logger(){
                public void log(String s){ GatewayService.this.log(s); }});
            String t=new SimpleDateFormat("MM/dd HH:mm",Locale.US).format(new Date());
            statusText="上次上傳 "+t+"（commit "+commit+"），共 "+readings.size()+" 顆";
            log(statusText);
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            nm.notify(1,notification(statusText));
        }catch(Exception e){
            statusText="錯誤: "+e.getMessage(); log(statusText);
        }finally{ busy=false; }
    }
    Notification notification(String text){
        String ch="gw";
        NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if(Build.VERSION.SDK_INT>=26)
            nm.createNotificationChannel(new NotificationChannel(ch,"電池閘道",NotificationManager.IMPORTANCE_LOW));
        Intent pi=new Intent(this,MainActivity.class);
        PendingIntent p=PendingIntent.getActivity(this,0,pi,PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,ch)
            .setContentTitle("新埔電池閘道").setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(p).setOngoing(true).build();
    }
    @Override public void onDestroy(){ running=false; handler.removeCallbacks(task); super.onDestroy(); }
}
