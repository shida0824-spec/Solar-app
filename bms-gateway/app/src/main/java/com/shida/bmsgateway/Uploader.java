package com.shida.bmsgateway;
import android.content.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;

/** Upload batteries.json to GitHub repo via Contents API using user-pasted PAT. */
public class Uploader {
    static final String REPO="shida0824-spec/Solar-app";
    static final String PATH="batteries.json";
    public interface Logger{ void log(String s); }

    public static String upload(Context ctx, List<DalyReader.Reading> readings, Logger logger) throws Exception {
        String token=ctx.getSharedPreferences("gw",Context.MODE_PRIVATE).getString("token","");
        if(token==null||token.trim().isEmpty()) throw new Exception("尚未設定 GitHub Token（主畫面貼上）");
        token=token.trim();
        String now=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss+08:00",Locale.US)
            .format(new Date());
        // timezone fixed +08:00 label; format in Taipei time
        SimpleDateFormat sdf=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+08:00'",Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("Asia/Taipei"));
        now=sdf.format(new Date());
        JSONArray arr=new JSONArray();
        for(int i=0;i<readings.size();i++){
            DalyReader.Reading r=readings.get(i);
            JSONObject o=new JSONObject();
            o.put("id",i+1); o.put("name",r.name);
            o.put("mac_suffix",r.mac.replace(":","").substring(8).toUpperCase(Locale.US));
            o.put("protocol",r.protocol==null?JSONObject.NULL:r.protocol);
            if(r.ok){
                o.put("voltage",Math.round(r.voltage*10)/10.0);
                o.put("diff_mv",r.diffMv);
                o.put("soc",Math.round(r.soc*10)/10.0);
                o.put("current",Math.round(r.current*10)/10.0);
                o.put("updated_at",now);
            }else{
                o.put("voltage",JSONObject.NULL); o.put("diff_mv",JSONObject.NULL);
                o.put("soc",JSONObject.NULL); o.put("current",JSONObject.NULL);
                o.put("updated_at",JSONObject.NULL); o.put("error",r.error==null?"讀取失敗":r.error);
            }
            arr.put(o);
        }
        JSONObject root=new JSONObject();
        root.put("updated_at",now); root.put("batteries",arr);
        String content=android.util.Base64.encodeToString(
            root.toString(1).getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);

        String sha=null;
        try{
            JSONObject cur=new JSONObject(http("GET","https://api.github.com/repos/"+REPO+"/contents/"+PATH,token,null));
            sha=cur.optString("sha",null);
        }catch(Exception e){ logger.log("取得現有 batteries.json sha 失敗（可能尚未建立）: "+e.getMessage()); }
        JSONObject body=new JSONObject();
        body.put("message","Update batteries "+now);
        body.put("content",content); body.put("branch","main");
        if(sha!=null) body.put("sha",sha);
        String resp=http("PUT","https://api.github.com/repos/"+REPO+"/contents/"+PATH,token,body.toString());
        JSONObject commit=new JSONObject(resp).optJSONObject("commit");
        return commit==null?"ok":commit.optString("sha","ok").substring(0,Math.min(7,commit.optString("sha","ok").length()));
    }
    static String http(String method,String url,String token,String body) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(20000); c.setReadTimeout(20000);
        c.setRequestProperty("Accept","application/vnd.github+json");
        c.setRequestProperty("Authorization","Bearer "+token);
        c.setRequestProperty("X-GitHub-Api-Version","2022-11-28");
        if(body!=null){ c.setDoOutput(true); c.setRequestProperty("Content-Type","application/json");
            try(OutputStream os=c.getOutputStream()){ os.write(body.getBytes(StandardCharsets.UTF_8)); } }
        int code=c.getResponseCode();
        InputStream is=code>=400?c.getErrorStream():c.getInputStream();
        String text=is==null?"":new String(readAll(is),StandardCharsets.UTF_8);
        if(code>=400) throw new Exception("GitHub HTTP "+code+": "+text.substring(0,Math.min(300,text.length())));
        return text;
    }
    static byte[] readAll(InputStream is) throws Exception {
        ByteArrayOutputStream b=new ByteArrayOutputStream(); byte[] buf=new byte[4096]; int n;
        while((n=is.read(buf))>0) b.write(buf,0,n); return b.toByteArray();
    }
}
