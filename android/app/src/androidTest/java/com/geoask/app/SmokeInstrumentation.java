package com.geoask.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Runs against the signed release APK; fixtures exist only inside this separate test APK. */
public final class SmokeInstrumentation extends Instrumentation {
    MainActivity activity;
    int checks;
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    void check(boolean condition,String message) throws Exception {if(!condition)throw new Exception(message);checks++;}
    String js(String script) throws Exception {
        CountDownLatch latch=new CountDownLatch(1);String[] value={null};
        runOnMainSync(()->activity.web.evaluateJavascript(script,result->{value[0]=result;latch.countDown();}));
        if(!latch.await(15,TimeUnit.SECONDS))throw new Exception("WebView JS timed out");
        return value[0];
    }
    void until(String expression) throws Exception {
        long end=System.currentTimeMillis()+45000;
        while(System.currentTimeMillis()<end){if("true".equals(js(expression)))return;Thread.sleep(150);}
        throw new Exception("Timed out: "+expression+" / "+js("document.querySelector('#status-text')?.textContent"));
    }
    void click(String selector) throws Exception {js("document.querySelector("+JSONObject.quote(selector)+").click()");}
    void input(String id,String value) throws Exception {js("document.getElementById("+JSONObject.quote(id)+").value="+JSONObject.quote(value));}
    static final class Fixture implements GeoEngine.Transport {
        int searches,segments;
        @Override public JSONObject post(String url,String key,JSONObject body) throws Exception {
            if(!body.getJSONArray("messages").getJSONObject(1).getString("content").contains("咖啡"))throw new Exception("Query was lost");
            return GeoEngine.obj("choices",new JSONArray().put(GeoEngine.obj("finish_reason","stop","message",GeoEngine.obj("content",
                "{\"stops\":[{\"intent\":\"咖啡\",\"modifiers\":[]},{\"intent\":\"健身\",\"modifiers\":[]}],\"travel_mode\":\"walking\"}"))));
        }
        @Override public JSONObject get(String url,JSONObject params) throws Exception {
            if(url.contains("place/text")){
                searches++;String q=params.getString("keywords");
                return GeoEngine.obj("status","1","count","2","pois",new JSONArray()
                    .put(GeoEngine.obj("name",q+"测试一店","type",q,"location","116.47,39.93"))
                    .put(GeoEngine.obj("name",q+"测试二店","type",q,"location","116.48,39.94")));
            }
            segments++;return GeoEngine.obj("status","1","route",GeoEngine.obj("paths",new JSONArray().put(
                GeoEngine.obj("distance","1200","duration","900","steps",new JSONArray().put(
                    GeoEngine.obj("instruction","沿测试道路前行","polyline","116.47,39.93;116.48,39.94"))))));
        }
    }
    @Override public void onStart(){
        Bundle report=new Bundle();
        try {
            Intent intent=new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity=(MainActivity)startActivitySync(intent);
            until("!document.body.classList.contains('is-busy')&&document.querySelector('.origin-marker')!==null");
            check(js("document.querySelector('#service-badge').textContent").contains("Android"),"Native Android config missing");
            check("true".equals(js("typeof GeoaskNative.request==='function'")),"Native bridge missing");
            check("true".equals(js("document.documentElement.classList.contains('android-app')")),"Mobile assets missing");
            check("true".equals(js("document.querySelectorAll('.glass-bevel').length>=8")),"Glass panels missing");
            android.graphics.Rect content=new android.graphics.Rect();
            runOnMainSync(()->activity.web.getGlobalVisibleRect(content));
            check(content.top>0,"Application overlaps the system status bar");
            until("['active','suspended','fallback'].includes(document.querySelector('.planner-glass-canvas')?.dataset.gpuState)");
            report.putString("glass",js("document.querySelector('.planner-glass-canvas').dataset.gpuState"));

            // Isolate this test from any saved real account. Nothing calls a paid API.
            Fixture fake=new Fixture();
            activity.vault.clear();
            activity.engine=new GeoEngine(fake,"Android smoke test prompt");
            click("#settings-button");
            check("true".equals(js("document.querySelector('#settings-dialog').open")),"Settings not open");
            js("window.__backDialogClosed=false;document.querySelector('#settings-dialog').addEventListener('close',()=>window.__backDialogClosed=true,{once:true})");
            runOnMainSync(activity::onBackPressed);
            until("window.__backDialogClosed===true&&!document.querySelector('#settings-dialog').open");
            check(!activity.isFinishing(),"Back closed the app instead of dismissing the dialog");
            click("#settings-button");
            input("llm-key","android-test-llm");input("amap-key","android-test-amap");
            js("document.querySelector('#remember').checked=true;document.querySelector('#settings-form').requestSubmit()");
            until("!document.body.classList.contains('is-busy')&&!document.querySelector('#settings-dialog').open");
            check(activity.engine.remember,"Remember setting not applied");
            JSONObject saved=activity.vault.load();
            check(saved.getString("api_key").equals("android-test-llm"),"Encrypted credentials did not round trip");
            String disk=getTargetContext().getSharedPreferences("connection",0).getString("encrypted","");
            check(!disk.contains("android-test-llm")&&!disk.contains("android-test-amap"),"Plaintext keys leaked");
            check(!activity.engine.config().toString().contains("android-test-"),"Keys returned to JS config");

            input("query","先喝咖啡，再去健身");js("document.querySelector('#query-form').requestSubmit()");
            until("!document.body.classList.contains('is-busy')&&document.querySelector('#candidates-dialog').open");
            check(fake.searches==2,"Sequential POI requests not made");
            check("true".equals(js("document.querySelectorAll('#stops .stop-place').length===2")),"Itinerary did not render");
            check("true".equals(js("document.querySelectorAll('.stop-marker').length===2")),"Stop markers missing");
            check("true".equals(js("document.querySelectorAll('#candidates-list .candidate').length===2")),"Candidate picker missing");
            click("#candidates-list .candidate");
            until("!document.body.classList.contains('is-busy')");
            js("document.querySelectorAll('dialog[open]').forEach(d=>d.close())");
            click("#plan-route");
            until("!document.body.classList.contains('is-busy')&&!document.querySelector('#route-metrics').hidden");
            check(fake.segments==2,"Route segments were not requested");
            check("true".equals(js("document.querySelector('.route-line').getAttribute('d').length>10")),"Route geometry did not render");
            click("#navigation-button");check("true".equals(js("document.querySelector('#navigation-dialog').open")),"Navigation dialog missing");
            check(js("document.querySelector('#navigation-list').textContent").contains("测试道路"),"Instructions missing");
            js("document.querySelectorAll('dialog[open]').forEach(d=>d.close())");
            check(activity.engine.csv(GeoEngine.obj("result_id",activity.engine.state().getJSONObject("result").getString("id"))).contains("咖啡"),"CSV content lost");

            click("#settings-button");click("#clear-settings");
            until("!document.body.classList.contains('is-busy')");
            check(activity.vault.load()==null,"Stored credentials not removed");
            check(!activity.engine.config().getBoolean("has_llm_key"),"In-memory credentials not cleared");
            js("document.querySelectorAll('dialog[open]').forEach(d=>d.close())");
            // Leave the actual release app at its real initial screen for a screenshot.
            activity.engine=new GeoEngine(new HttpsTransport(),"smoke complete");
            runOnMainSync(()->activity.web.reload());
            until("!document.body.classList.contains('is-busy')&&document.querySelector('.origin-marker')!==null");
            report.putString("stream","PASS: "+checks+" Android release checks; glass="+report.getString("glass")+"; fixture APIs only.\n");
            report.putInt("checks",checks);finish(Activity.RESULT_OK,report);
        }catch(Exception e){
            report.putString("stream","FAIL: "+e.toString()+"\n");finish(Activity.RESULT_CANCELED,report);
        }
    }
}
