package com.shida.bmsgateway;
import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    TextView status, logView; EditText tokenField;
    final Handler handler=new Handler(Looper.getMainLooper());
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setPadding(40,40,40,40);
        scroll.addView(root);
        TextView title=new TextView(this); title.setText("新埔電池閘道"); title.setTextSize(24); root.addView(title);
        TextView desc=new TextView(this);
        desc.setText("藍牙直讀三顆達力 BMS，每 30 分鐘上傳電壓/壓差/SOC 到太陽能 app。\n首次設定：1) 貼上 GitHub Token 並儲存 2) 按「啟動服務」並允許藍牙權限 3) 關閉電池最佳化。\n注意：讀取時請關閉 SMART BMS App（藍牙一次只能連一個）。");
        root.addView(desc);
        tokenField=new EditText(this);
        tokenField.setHint("貼上 GitHub fine-grained PAT（僅 Solar-app repo、Contents 讀寫）");
        tokenField.setInputType(0x00000081); // textPassword
        String saved=getSharedPreferences("gw",MODE_PRIVATE).getString("token","");
        if(saved!=null&&!saved.isEmpty()) tokenField.setHint("Token 已儲存（要換再貼新的）");
        root.addView(tokenField);
        Button save=new Button(this); save.setText("儲存 Token");
        save.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
            String t=tokenField.getText().toString().trim();
            if(t.isEmpty()){ toast("先貼上 Token"); return; }
            getSharedPreferences("gw",MODE_PRIVATE).edit().putString("token",t).apply();
            tokenField.setText(""); toast("Token 已儲存（僅存在本機）");
            GatewayService.addLog("Token 已更新");
        }});
        root.addView(save);
        Button start=new Button(this); start.setText("啟動服務（每 30 分鐘自動讀）");
        start.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
            requestPerms(); startSvc(null);
        }});
        root.addView(start);
        Button now=new Button(this); now.setText("立即讀一次");
        now.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
            requestPerms(); startSvc(GatewayService.ACTION_READ_NOW);
        }});
        root.addView(now);
        Button batt=new Button(this); batt.setText("關閉電池最佳化（建議）");
        batt.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
            try{ Intent i=new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:"+getPackageName())); startActivity(i); }
            catch(Exception e){ toast("請到系統設定 > 電池 > 忽略最佳化 手動設定"); }
        }});
        root.addView(batt);
        status=new TextView(this); status.setTextSize(16); root.addView(status);
        logView=new TextView(this); logView.setTextSize(12); root.addView(logView);
        setContentView(scroll);
        requestPerms();
        handler.post(new Runnable(){ public void run(){
            status.setText("狀態："+GatewayService.statusText);
            logView.setText(GatewayService.logBuf.toString());
            handler.postDelayed(this,2000);
        }});
    }
    void startSvc(String action){
        Intent i=new Intent(this,GatewayService.class);
        if(action!=null) i.setAction(action);
        if(Build.VERSION.SDK_INT>=26) startForegroundService(i); else startService(i);
        toast("服務已啟動");
    }
    void requestPerms(){
        List<String> need=new ArrayList<>();
        String[] perms=Build.VERSION.SDK_INT>=31
            ? new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.POST_NOTIFICATIONS}
            : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        for(String p:perms) if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED) need.add(p);
        if(!need.isEmpty()) requestPermissions(need.toArray(new String[0]),1);
    }
    void toast(String s){ Toast.makeText(this,s,Toast.LENGTH_SHORT).show(); }
}
