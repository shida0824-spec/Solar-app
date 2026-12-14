package com.shida.bmsgateway;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.*;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.*;

/**
 * Daly BMS BLE reader. Protocols (public sources, see README):
 *  - D2 Modbus-over-BLE (H/K/M/S series, SMART BMS app): read regs 0x0000..,
 *    pack V 0x28/10, current (0x29-30000)/10, SOC 0x2A/10, diff mV 0x38.
 *  - 81 Modbus-over-BLE (2024+ boards): V 0x38/10, I 0x39, SOC 0x3A/10,
 *    diff = max cell 0x3E - min cell 0x40 (mV).
 *  - Classic A5 frames (pre-2022): 0x90 totals, 0x91 cell extremes.
 * GATT service FFF0, notify FFF1, write FFF2 for all three.
 */
@SuppressLint("MissingPermission")
public class DalyReader {
    public static class Reading {
        public String name, mac, protocol;
        public double voltage, current, soc;
        public int diffMv;
        public boolean ok;
        public String error;
    }
    public interface Logger { void log(String s); }

    static final UUID SVC = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb");
    static final UUID NOTIFY = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb");
    static final UUID WRITE = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context ctx; private final Logger logger;
    public DalyReader(Context c, Logger l){ ctx=c; logger=l; }
    void log(String s){ logger.log(s); }

    /** Scan 12s, return Daly-like devices sorted by MAC (stable numbering). */
    public List<BluetoothDevice> scan() throws Exception {
        BluetoothManager bm=(BluetoothManager)ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter ad=bm.getAdapter();
        if(ad==null||!ad.isEnabled()) throw new Exception("藍牙未開啟");
        Map<String,BluetoothDevice> found=new TreeMap<>();
        Map<String,Integer> rssi=new HashMap<>();
        CountDownLatch done=new CountDownLatch(1);
        ScanCallback cb=new ScanCallback(){
            public void onScanResult(int t, ScanResult r){
                BluetoothDevice d=r.getDevice();
                String name=null; try{ name=d.getName(); }catch(Exception e){}
                boolean svc=false;
                if(r.getScanRecord()!=null && r.getScanRecord().getServiceUuids()!=null)
                    for(ParcelUuid u: r.getScanRecord().getServiceUuids())
                        if(u.getUuid().equals(SVC)) svc=true;
                String up=name==null?"":name.toUpperCase(Locale.US);
                boolean named=up.contains("DL-")||up.contains("DALY")||up.contains("SMART")||up.contains("BMS")
                    || "2batt".equals(name) || "太陽能冷氣1F".equals(name) || "3".equals(name);
                if(svc||named){
                    if(!found.containsKey(d.getAddress()))
                        log("掃到: "+(name==null?"(無名稱)":name)+" "+d.getAddress()+" RSSI "+r.getRssi()+(svc?" [FFF0]":""));
                    found.put(d.getAddress(),d); rssi.put(d.getAddress(),r.getRssi());
                }
            }
            public void onScanFailed(int e){ log("掃描失敗 code="+e); done.countDown(); }
        };
        ScanSettings st=new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        ad.getBluetoothLeScanner().startScan(null,st,cb);
        Thread.sleep(12000);
        ad.getBluetoothLeScanner().stopScan(cb);
        log("掃描完成，共 "+found.size()+" 顆疑似達力 BMS");
        // Prefer the three known batteries, in this display order, by exact name.
        String[] prefer={"2batt","太陽能冷氣1F","3"};
        List<BluetoothDevice> out=new ArrayList<>();
        for(String pn: prefer) for(BluetoothDevice d: found.values()){
            String n=null; try{ n=d.getName(); }catch(Exception e){}
            if(pn.equals(n) && !out.contains(d)) out.add(d);
        }
        for(BluetoothDevice d: found.values()) if(!out.contains(d)) out.add(d);
        return out;
    }

    static byte[] modbusRead(int id,int reg,int count){
        byte[] f={(byte)id,0x03,(byte)(reg>>8),(byte)reg,(byte)(count>>8),(byte)count,0,0};
        int crc=0xFFFF;
        for(int i=0;i<6;i++){ crc^=f[i]&0xFF; for(int b=0;b<8;b++) crc=(crc&1)!=0?(crc>>1)^0xA001:crc>>1; }
        f[6]=(byte)(crc&0xFF); f[7]=(byte)(crc>>8); return f;
    }
    static byte[] a5(int cmd){
        byte[] f=new byte[13]; f[0]=(byte)0xA5; f[1]=(byte)0x80; f[2]=(byte)cmd; f[3]=0x08;
        int s=0; for(int i=0;i<12;i++) s+=f[i]&0xFF; f[12]=(byte)s; return f;
    }
    static String hex(byte[] b){ StringBuilder s=new StringBuilder(); for(byte x:b) s.append(String.format("%02X ",x)); return s.toString().trim(); }

    /** Connect one device, probe D2 -> 81 -> A5, return reading. */
    public Reading read(BluetoothDevice dev){
        Reading r=new Reading();
        r.mac=dev.getAddress();
        try{ r.name=dev.getName(); }catch(Exception e){}
        if(r.name==null) r.name="DL-"+r.mac.substring(12).replace(":","");
        final ByteArrayOutputStream buf=new ByteArrayOutputStream();
        final Object lock=new Object();
        final CountDownLatch connected=new CountDownLatch(1);
        final BluetoothGatt[] gattRef=new BluetoothGatt[1];
        BluetoothGattCallback cb=new BluetoothGattCallback(){
            public void onConnectionStateChange(BluetoothGatt g,int status,int newState){
                log(r.name+" 連線狀態 "+newState+" status="+status);
                if(newState==BluetoothProfile.STATE_CONNECTED){ gattRef[0]=g; g.requestMtu(512); g.discoverServices(); }
                else connected.countDown();
            }
            public void onServicesDiscovered(BluetoothGatt g,int status){
                BluetoothGattService s=g.getService(SVC);
                if(s==null){ log(r.name+" 找不到 FFF0 服務，服務清單: "+g.getServices()); connected.countDown(); return; }
                BluetoothGattCharacteristic n=s.getCharacteristic(NOTIFY);
                if(n!=null){ g.setCharacteristicNotification(n,true);
                    BluetoothGattDescriptor d=n.getDescriptor(CCCD);
                    if(d!=null){ d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE); g.writeDescriptor(d); }
                }
                connected.countDown();
            }
            public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
                byte[] v=c.getValue();
                synchronized(lock){ buf.write(v,0,v.length); lock.notifyAll(); }
            }
        };
        BluetoothGatt gatt=dev.connectGatt(ctx,false,cb,BluetoothDevice.TRANSPORT_LE);
        try{
            if(!connected.await(15,TimeUnit.SECONDS)){ r.error="連線逾時"; return r; }
            Thread.sleep(600);
            BluetoothGattService s=gatt.getService(SVC);
            if(s==null){ r.error="無 FFF0 服務"; return r; }
            BluetoothGattCharacteristic w=s.getCharacteristic(WRITE);
            if(w==null){ r.error="無 FFF2 寫入特徵"; return r; }

            // 1) D2 Modbus: regs 0x00..0x38 (57 regs)
            byte[] resp=exchange(gatt,w,buf,lock,modbusRead(0xD2,0x0000,0x0039),3500);
            if(resp!=null && parseModbus(resp,0xD2,r)){ r.protocol="D2"; r.ok=true; return r; }
            // 2) 81 Modbus: regs 0x00..0x40 (65 regs)
            resp=exchange(gatt,w,buf,lock,modbusRead(0x81,0x0000,0x0041),3500);
            if(resp!=null && parseModbus(resp,0x81,r)){ r.protocol="81"; r.ok=true; return r; }
            // 3) Classic A5
            byte[] r90=exchange(gatt,w,buf,lock,a5(0x90),2500);
            byte[] r91=exchange(gatt,w,buf,lock,a5(0x91),2500);
            if(r90!=null && parseA5(r90,r91,r)){ r.protocol="A5"; r.ok=true; return r; }
            r.error="三種協定都無回應（原始資料見 log）";
            return r;
        }catch(Exception e){ r.error=e.toString(); return r; }
        finally{ try{ gatt.disconnect(); gatt.close(); }catch(Exception e){} }
    }

    byte[] exchange(BluetoothGatt g,BluetoothGattCharacteristic w,ByteArrayOutputStream buf,Object lock,byte[] req,long waitMs) throws Exception {
        synchronized(lock){ buf.reset(); }
        log("送出 "+hex(req));
        w.setValue(req);
        w.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        if(!g.writeCharacteristic(w)) log("writeCharacteristic 回傳 false");
        long end=System.currentTimeMillis()+waitMs;
        synchronized(lock){
            while(System.currentTimeMillis()<end){
                byte[] cur=buf.toByteArray();
                if(complete(cur)) break;
                lock.wait(Math.max(50,end-System.currentTimeMillis()));
            }
        }
        byte[] cur=buf.toByteArray();
        log("收到 "+cur.length+" bytes: "+hex(cur.length>80?Arrays.copyOf(cur,80):cur)+(cur.length>80?" …":""));
        return cur.length==0?null:cur;
    }
    boolean complete(byte[] b){
        if(b.length>=3 && (b[0]==(byte)0xD2||b[0]==(byte)0x81) && b[1]==0x03){
            int need=3+(b[2]&0xFF)+2; return b.length>=need;
        }
        if(b.length>=13 && b[0]==(byte)0xA5) return true;
        return false;
    }
    static int reg(byte[] resp,int idx){ int o=3+idx*2; return ((resp[o]&0xFF)<<8)|(resp[o+1]&0xFF); }
    boolean parseModbus(byte[] resp,int id,Reading r){
        // find frame start
        int start=-1;
        for(int i=0;i+2<resp.length;i++) if(resp[i]==(byte)id && resp[i+1]==0x03){ start=i; break; }
        if(start<0) return false;
        byte[] f=Arrays.copyOfRange(resp,start,resp.length);
        int bytes=f[2]&0xFF;
        if(f.length<3+bytes) { log("Modbus 回應不完整 bytes="+bytes+" got="+f.length); return false; }
        int regs=bytes/2;
        try{
            if(id==0xD2){
                if(regs<=0x38) return false;
                r.voltage=reg(f,0x28)/10.0; r.current=(reg(f,0x29)-30000)/10.0;
                r.soc=reg(f,0x2A)/10.0; r.diffMv=reg(f,0x38);
                if(r.diffMv==0) r.diffMv=reg(f,0x2B)-reg(f,0x2C);
            }else{
                if(regs<=0x40) return false;
                r.voltage=reg(f,0x38)/10.0; r.current=(reg(f,0x39)-30000)/10.0;
                r.soc=reg(f,0x3A)/10.0; r.diffMv=reg(f,0x3E)-reg(f,0x40);
            }
        }catch(Exception e){ log("Modbus 解析錯誤 "+e); return false; }
        return r.voltage>0 && r.voltage<200;
    }
    boolean parseA5(byte[] r90,byte[] r91,Reading r){
        byte[] f=null;
        for(int i=0;i+12<r90.length;i++) if(r90[i]==(byte)0xA5 && r90[i+2]==(byte)0x90){ f=Arrays.copyOfRange(r90,i,i+13); break; }
        if(f==null) return false;
        r.voltage=(((f[4]&0xFF)<<8)|(f[5]&0xFF))/10.0;
        r.current=((((f[8]&0xFF)<<8)|(f[9]&0xFF))-30000)/10.0;
        r.soc=(((f[10]&0xFF)<<8)|(f[11]&0xFF))/10.0;
        r.diffMv=0;
        if(r91!=null) for(int i=0;i+12<r91.length;i++)
            if(r91[i]==(byte)0xA5 && r91[i+2]==(byte)0x91){
                int max=((r91[i+4]&0xFF)<<8)|(r91[i+5]&0xFF);
                int min=((r91[i+7]&0xFF)<<8)|(r91[i+8]&0xFF);
                r.diffMv=max-min; break;
            }
        return r.voltage>0 && r.voltage<200;
    }
}
