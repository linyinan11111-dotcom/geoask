package com.geoask.app;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** No redirects: provider keys must never be forwarded to a different host. */
final class HttpsTransport implements GeoEngine.Transport {
    @Override public JSONObject post(String url, String key, JSONObject body) throws Exception {
        return request(url, key, body);
    }
    @Override public JSONObject get(String url, JSONObject parameters) throws Exception {
        StringBuilder query = new StringBuilder(url).append('?');
        for (java.util.Iterator<String> keys=parameters.keys(); keys.hasNext();) {
            String name=keys.next();
            query.append(URLEncoder.encode(name,"UTF-8")).append('=')
                .append(URLEncoder.encode(parameters.get(name).toString(),"UTF-8")).append('&');
        }
        return request(query.toString(), null, null);
    }
    private JSONObject request(String url, String key, JSONObject body) throws Exception {
        HttpsURLConnection c = null;
        try {
            if (!url.startsWith("https://")) throw new GeoEngine.UserError("接口必须使用 HTTPS。");
            c = (HttpsURLConnection)new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000); c.setReadTimeout(body==null?20000:45000);
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("User-Agent","geoask-android/0.2.2");
            if (body!=null) {
                c.setRequestMethod("POST"); c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                c.setRequestProperty("Authorization","Bearer "+key);
                byte[] data=body.toString().getBytes(StandardCharsets.UTF_8); c.setFixedLengthStreamingMode(data.length);
                try(var stream=c.getOutputStream()){stream.write(data);}
            }
            int status=c.getResponseCode();
            if (status<200||status>=300) throw new GeoEngine.UserError("接口请求失败（HTTP "+status+"），请检查地址、密钥或配额。");
            try(InputStream stream=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] block=new byte[8192]; int count;
                while((count=stream.read(block))!=-1) {
                    out.write(block,0,count);
                    if(out.size()>2_000_000) throw new GeoEngine.UserError("接口响应过大，请简化查询。");
                }
                return new JSONObject(out.toString("UTF-8"));
            }
        } catch(GeoEngine.UserError e){ throw e; }
        catch(Exception e){ throw new GeoEngine.UserError("无法连接接口或响应无效，请检查网络和配置。"); }
        finally { if(c!=null)c.disconnect(); }
    }
}
