package com.geoask.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Android online engine. Coordinates are WGS84 internally, GCJ-02 at Amap boundaries. */
public final class GeoEngine {
    public interface Transport {
        JSONObject post(String url, String key, JSONObject body) throws Exception;
        JSONObject get(String url, JSONObject parameters) throws Exception;
    }
    public interface Progress { void update(String message); }
    public static final class UserError extends Exception {
        public UserError(String text) { super(text); }
    }
    final Transport http;
    final String prompt;
    JSONObject llm;
    String apiKey = "", amapKey = "", securityCode = "", warning = "";
    boolean remember;
    private JSONObject result, route, parking, routeParking;

    public GeoEngine(Transport transport, String planPrompt) throws Exception {
        http = transport; prompt = planPrompt;
        llm = obj("base_url", "https://api.deepseek.com", "model", "deepseek-chat",
            "response_format", "json_object", "api_key_env", "DEEPSEEK_API_KEY", "timeout_seconds", 30);
    }
    public static JSONObject obj(Object... pairs) throws Exception {
        JSONObject o = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) o.put((String)pairs[i], pairs[i+1] == null ? JSONObject.NULL : pairs[i+1]);
        return o;
    }
    public static JSONArray point(double x, double y) { return new JSONArray(java.util.Arrays.asList(x, y)); }
    static JSONObject copy(JSONObject o) throws Exception { return new JSONObject(o.toString()); }
    synchronized JSONObject config() throws Exception {
        return obj("version", "0.2.2", "platform", "android", "desktop", false,
            "center", point(116.46,39.92), "radius", 1000, "limit", 10, "online", true,
            "map", obj("tile_url", "https://webrd01.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=7&x={x}&y={y}&z={z}",
                "coordinate_system", "gcj02", "attribution", "© 高德地图"),
            "llm", copy(llm), "has_llm_key", !apiKey.isEmpty(), "has_amap_key", !amapKey.isEmpty(),
            "has_security_code", !securityCode.isEmpty(), "remember", remember, "warning", warning);
    }
    synchronized JSONObject state() throws Exception {
        return obj("result", result == null ? null : copy(result), "route", route == null ? null : copy(route),
            "parking", parking == null ? null : copy(parking), "route_parking", routeParking == null ? null : copy(routeParking));
    }
    synchronized void reset() { result = route = parking = routeParking = null; }
    synchronized void clearRoute() { route = parking = routeParking = null; }
    synchronized void restore(JSONObject profile) throws Exception {
        llm = profile.getJSONObject("llm");
        validateEndpoint(llm.getString("base_url"));
        apiKey = profile.getString("api_key"); amapKey = profile.getString("amap_key");
        securityCode = profile.optString("security_code"); remember = true;
    }
    synchronized JSONObject profile() throws Exception {
        return obj("llm", copy(llm), "api_key", apiKey, "amap_key", amapKey, "security_code", securityCode);
    }
    /** Same service identity keeps the hidden key. A different host, port, or path does not. */
    static boolean sameEndpoint(String left, String right) {
        try {
            URI a = new URI(left), b = new URI(right);
            if (a.getHost() == null || b.getHost() == null) return false;
            String hostA = java.net.IDN.toASCII(a.getHost()), hostB = java.net.IDN.toASCII(b.getHost());
            String pathA = a.getPath() == null ? "" : a.getPath().replaceAll("/+$", "");
            String pathB = b.getPath() == null ? "" : b.getPath().replaceAll("/+$", "");
            return a.getScheme().equalsIgnoreCase(b.getScheme()) && hostA.equalsIgnoreCase(hostB)
                && a.getPort() == b.getPort() && pathA.equals(pathB);
        } catch (Exception e) { return false; }
    }
    static void validateEndpoint(String url) throws Exception {
        URI u;
        try { u = new URI(url); } catch (Exception e) { throw new UserError("请输入有效的 HTTPS 接口地址。"); }
        if (!"https".equals(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null
            || u.getQuery() != null || u.getFragment() != null)
            throw new UserError("安卓版接口地址须使用 HTTPS，且不能包含密钥、查询参数或账号。");
    }
    synchronized JSONObject settings(JSONObject data) throws Exception {
        JSONObject next = data.getJSONObject("llm");
        String url = text(next, "base_url", 2048), model = text(next, "model", 200);
        validateEndpoint(url);
        String format = next.getString("response_format");
        if (!java.util.Arrays.asList("json_object", "structured").contains(format)) throw new UserError("返回格式无效。");
        String key = sameEndpoint(url, llm.getString("base_url")) ? apiKey : "";
        key = key(data, "api_key", key);
        String amap = key(data, "amap_key", amapKey), code = key(data, "security_code", securityCode);
        llm = obj("base_url", url, "model", model, "response_format", format,
            "api_key_env", "DEEPSEEK_API_KEY", "timeout_seconds", 30);
        apiKey = key; amapKey = amap; securityCode = code;
        remember = data.optBoolean("remember"); warning = ""; reset();
        return config();
    }
    synchronized void clearSettings() throws Exception {
        apiKey = amapKey = securityCode = ""; remember = false; warning = ""; reset();
    }
    static String key(JSONObject data, String name, String current) throws Exception {
        if (!data.has(name)) return current;
        Object value = data.get(name);
        if (!(value instanceof String) || ((String)value).length() > 4096) throw new UserError("密钥格式无效。");
        String s = ((String)value).trim();
        if (s.contains("\r") || s.contains("\n")) throw new UserError("密钥格式无效。");
        return s;
    }
    static String text(JSONObject o, String name, int max) throws Exception {
        Object v = o.get(name);
        if (!(v instanceof String) || ((String)v).trim().isEmpty() || ((String)v).length() > max)
            throw new UserError("请检查输入文字和接口配置。");
        return ((String)v).trim();
    }
    static double number(JSONObject o, String name, double low, double high) throws Exception {
        Object raw = o.get(name);
        if (!(raw instanceof Number)) throw new UserError("数值格式无效。");
        double value = ((Number)raw).doubleValue();
        if (!Double.isFinite(value) || value < low || value > high) throw new UserError("数值超出有效范围。");
        return value;
    }
    static int index(JSONObject o, String name, int length) throws Exception {
        double n = number(o, name, 0, length - 1);
        if (n != Math.floor(n)) throw new UserError("请选择有效的地点。");
        return (int)n;
    }
    static JSONArray coordinates(JSONArray a) throws Exception {
        if (a.length() != 2) throw new UserError("请设置有效的起点经纬度。");
        for (int i=0;i<2;i++) {
            Object raw = a.get(i);
            if (!(raw instanceof Number) || !Double.isFinite(((Number)raw).doubleValue())
                || Math.abs(((Number)raw).doubleValue()) > (i==0?180:90)) throw new UserError("经纬度超出有效范围。");
        }
        return new JSONArray(a.toString());
    }
    public JSONObject perform(String action, JSONObject data, Progress progress) throws Exception {
        switch (action) {
            case "query": query(data, progress); break;
            case "select": select(data, progress); break;
            case "route": planRoute(data, progress); break;
            case "parking": findParking(data, progress); break;
            case "reset": reset(); break;
            default: throw new UserError("不支持的操作。");
        }
        return state();
    }
    JSONObject parsePlan(String query) throws Exception {
        if (apiKey.isEmpty()) throw new UserError("请先在接口设置中填写语言模型密钥。");
        JSONObject format = obj("type", "json_object");
        if (llm.getString("response_format").equals("structured"))
            format = obj("type", "json_schema", "json_schema", obj("name", "GeoPlan", "strict", true, "schema", planSchema()));
        JSONObject body = obj("model", llm.getString("model"), "max_tokens", 1400,
            "messages", new JSONArray().put(obj("role", "system", "content", prompt)).put(obj("role", "user", "content", query)),
            "response_format", format);
        String base = llm.getString("base_url").replaceAll("/+$", "");
        JSONObject response = http.post(base + "/chat/completions", apiKey, body);
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new UserError("语言接口返回空响应，请重试。");
        JSONObject choice = choices.getJSONObject(0), message = choice.getJSONObject("message");
        if (!"stop".equals(choice.optString("finish_reason")) || !message.isNull("refusal"))
            throw new UserError("行程解析被拒绝或输出不完整，请简化到 6 站以内。");
        JSONObject plan;
        try { plan = new JSONObject(message.getString("content")); }
        catch (Exception e) { throw new UserError("语言接口没有返回有效的行程 JSON，请检查接口配置。"); }
        validatePlan(plan);
        return plan;
    }
    static JSONObject planSchema() throws Exception {
        JSONObject string = obj("type", "string");
        JSONObject stop = obj("type", "object", "additionalProperties", false,
            "properties", obj("intent", string, "modifiers", obj("type", "array", "items", string),
                "place_name", obj("type", new JSONArray().put("string").put("null")),
                "place_candidates", obj("type", "array", "items", string)),
            "required", new JSONArray(java.util.Arrays.asList("intent", "modifiers", "place_name", "place_candidates")));
        return obj("type", "object", "additionalProperties", false,
            "properties", obj("stops", obj("type", "array", "items", stop),
                "travel_mode", obj("type", "string", "enum", new JSONArray(java.util.Arrays.asList("walking", "cycling", "driving")))),
            "required", new JSONArray(java.util.Arrays.asList("stops", "travel_mode")));
    }
    static void validatePlan(JSONObject plan) throws Exception {
        if (plan.length() != 2 || !java.util.Arrays.asList("walking", "cycling", "driving").contains(plan.optString("travel_mode")))
            throw new UserError("语言接口返回的行程格式无效。");
        JSONArray stops = plan.getJSONArray("stops");
        if (stops.length() < 1 || stops.length() > 6) throw new UserError("每次支持 1–6 个目的地。");
        for (int i=0;i<stops.length();i++) {
            JSONObject s = stops.getJSONObject(i);
            for (java.util.Iterator<String> keys=s.keys(); keys.hasNext();) {
                String k=keys.next();
                if (!java.util.Arrays.asList("intent", "modifiers", "place_name", "place_candidates").contains(k))
                    throw new UserError("语言接口包含无效字段，请重新解析。");
            }
            String intent = text(s, "intent", 300);
            boolean named = !s.isNull("place_name") && !s.optString("place_name").trim().isEmpty();
            if (!named && java.util.Arrays.asList("不明确", "未知", "unknown", "unclear", "不明", "无法识别")
                .contains(intent.toLowerCase(Locale.ROOT)))
                throw new UserError("未能理解目的地，请输入具体地点名称或明确的活动类别。");
            if (!s.isNull("place_name")) text(s, "place_name", 300);
            for (String field : java.util.Arrays.asList("modifiers", "place_candidates")) {
                if (!s.has(field)) s.put(field, new JSONArray());
                JSONArray values = s.getJSONArray(field);
                if (values.length() > (field.equals("place_candidates")?4:20)) throw new UserError("语言接口返回内容过多。");
                for (int n=0;n<values.length();n++) if (!(values.get(n) instanceof String) || values.getString(n).length()>300)
                    throw new UserError("语言接口返回的描述格式无效。");
            }
            if (!s.has("place_name")) s.put("place_name", JSONObject.NULL);
        }
    }
    void query(JSONObject data, Progress p) throws Exception {
        String query = text(data, "query", 4000);
        JSONArray center = coordinates(data.getJSONArray("center"));
        double radius = number(data, "radius", 1, 100000);
        int limit = (int)number(data, "limit", 1, 25);
        if (amapKey.isEmpty()) throw new UserError("请先配置高德 Web 服务 Key。");
        reset(); p.update("正在理解行程顺序与出行方式…");
        JSONObject plan = parsePlan(query);
        JSONObject next = obj("id", UUID.randomUUID().toString(), "query", query, "center", center,
            "radius", radius, "limit", limit, "dry_run", data.optBoolean("dry_run"),
            "travel_mode", plan.getString("travel_mode"));
        JSONArray stops = fillStops(plan.getJSONArray("stops"), new JSONArray(), next, p);
        if (!next.getBoolean("dry_run") && stops.getJSONObject(0).getJSONArray("candidates").length()==0)
            throw new UserError(stops.getJSONObject(0).getString("blocked_reason"));
        next.put("stops", stops); next.put("note", note(stops, next.getBoolean("dry_run")));
        synchronized(this) { result = next; }
    }
    JSONArray fillStops(JSONArray intents, JSONArray prefix, JSONObject request, Progress p) throws Exception {
        JSONArray stops = new JSONArray(prefix.toString());
        JSONArray center = request.getJSONArray("center");
        if (stops.length()>0) center = selectedPoint(stops.getJSONObject(stops.length()-1));
        for (int i=0;i<intents.length();i++) {
            JSONObject intent = copy(intents.getJSONObject(i));
            String query = intent.isNull("place_name") ? intent.getString("intent") : intent.getString("place_name");
            JSONObject stop = obj("intent", intent, "candidates", new JSONArray(), "selected_index", null, "blocked_reason", "");
            if (center == null) stop.put("blocked_reason", "请先为前一站选定地点，再查找这一站。");
            else if (request.getBoolean("dry_run")) stop.put("blocked_reason", "预览：未执行地点查询。");
            else {
                p.update("正在查找第 " + (stops.length()+1) + " 站：" + query);
                JSONArray rows = search(query, center, intent.isNull("place_name")?request.getDouble("radius"):50000, request.getInt("limit"));
                stop.put("candidates", rows);
                if (rows.length()==0) stop.put("blocked_reason", "高德未找到“" + query + "”，请补充名称或增大范围。");
                else if (!intent.isNull("place_name") && (rows.getJSONObject(0).optInt("name_match_count", rows.length())>1
                    || !nameKey(query).equals(nameKey(rows.getJSONObject(0).getString("name")))))
                    stop.put("blocked_reason", "请确认具体地点，再继续查询后续站点。");
                else stop.put("selected_index", 0);
            }
            stops.put(stop); center = selectedPoint(stop);
        }
        return stops;
    }
    /** Mirrors geoask_service.name_key: NFKC, drop whitespace, casefold as far as the JDK allows. */
    static String nameKey(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFKC).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
    static JSONArray selectedPoint(JSONObject stop) throws Exception {
        if (stop.isNull("selected_index")) return null;
        JSONObject row = stop.getJSONArray("candidates").getJSONObject(stop.getInt("selected_index"));
        return point(row.getDouble("longitude"), row.getDouble("latitude"));
    }
    static String note(JSONArray stops, boolean preview) throws Exception {
        StringBuilder s = new StringBuilder("数据来源：高德在线服务；按输入顺序查询和规划。\n");
        if (preview) s.append("仅解析需求，未执行地点搜索。\n");
        for (int i=0;i<stops.length();i++) {
            JSONArray modifiers = stops.getJSONObject(i).getJSONObject("intent").getJSONArray("modifiers");
            if (modifiers.length()>0) s.append("第").append(i+1).append("站未应用描述条件：").append(modifiers.join("、")).append("\n");
        }
        return s.toString().trim();
    }
    synchronized JSONObject require(JSONObject data) throws Exception {
        if (result == null || !result.getString("id").equals(data.optString("result_id"))) throw new UserError("行程已变化，请重新查询。");
        return copy(result);
    }
    void select(JSONObject data, Progress p) throws Exception {
        JSONObject next = require(data); JSONArray old = next.getJSONArray("stops");
        if (next.getBoolean("dry_run")) throw new UserError("预览模式不能选点。");
        int stopIndex = index(data, "stop", old.length());
        JSONObject stop = copy(old.getJSONObject(stopIndex));
        int selected = index(data, "index", stop.getJSONArray("candidates").length());
        stop.put("selected_index", selected); stop.put("blocked_reason", "");
        clearRoute();
        JSONArray prefix = new JSONArray(), rest = new JSONArray();
        for (int i=0;i<stopIndex;i++) prefix.put(old.getJSONObject(i));
        prefix.put(stop);
        for (int i=stopIndex+1;i<old.length();i++) rest.put(old.getJSONObject(i).getJSONObject("intent"));
        next.put("stops", fillStops(rest, prefix, next, p));
        next.put("id", UUID.randomUUID().toString());
        synchronized(this) { result = next; }
    }
    JSONArray search(String query, JSONArray center, double radius, int limit) throws Exception {
        JSONArray gcj = toGCJ(center);
        JSONObject params = amapParameters();
        params.put("keywords", query); params.put("location", coordinateString(gcj));
        params.put("radius", Math.min(50000,(int)radius)); params.put("page_size", limit);
        params.put("page_num", 1); params.put("output", "json"); params.put("show_fields", "business");
        JSONObject response = http.get("https://restapi.amap.com/v5/place/text", params);
        checkAmap(response, false);
        JSONArray raw = response.optJSONArray("pois"); List<JSONObject> rows = new ArrayList<>();
        if (raw != null) for (int i=0;i<raw.length();i++) {
            JSONObject poi = raw.optJSONObject(i); if (poi==null) continue;
            JSONArray wgs;
            try { wgs = toWGS(parseCoordinate(poi.getString("location"))); } catch (Exception ignored) { continue; }
            rows.add(obj("name", poi.optString("name", "未命名地点"), "category", poi.optString("type", "地点"),
                "name_match_count", response.optInt("count", raw.length()), "longitude", wgs.getDouble(0), "latitude", wgs.getDouble(1),
                "dist_m", distance(center,wgs), "source", "高德地图"));
        }
        rows.sort(Comparator.comparingDouble((JSONObject o) -> o.optDouble("dist_m")).thenComparing(o -> o.optString("name")));
        return new JSONArray(rows);
    }
    JSONObject amapParameters() throws Exception {
        if (amapKey.isEmpty()) throw new UserError("请先配置高德 Web 服务 Key。");
        JSONObject params = obj("key", amapKey);
        if (!securityCode.isEmpty()) params.put("jscode", securityCode);
        return params;
    }
    static void checkAmap(JSONObject response, boolean cycling) throws Exception {
        boolean ok = cycling ? "0".equals(response.optString("errcode", "-1")) : "1".equals(response.optString("status"));
        if (!ok) {
            String code = response.optString("infocode", response.optString("errcode", "未知"));
            if (!code.matches("[0-9]{1,8}")) code = "未知";
            throw new UserError("高德服务未完成请求（"+code+"），请检查 Web 服务 Key、配额和网络。");
        }
    }
    static JSONArray routePoints(JSONObject r) throws Exception {
        if (r.getBoolean("dry_run")) throw new UserError("预览模式不能规划路线。");
        JSONArray points = new JSONArray().put(r.getJSONArray("center")), stops = r.getJSONArray("stops");
        for (int i=0;i<stops.length();i++) {
            JSONArray p = selectedPoint(stops.getJSONObject(i));
            if (p==null) throw new UserError("请先在弹窗中选定每一站的地点。");
            points.put(p);
        }
        return points;
    }
    void findParking(JSONObject data, Progress p) throws Exception {
        JSONObject r = require(data); JSONArray points = routePoints(r);
        double radius = number(data,"radius",1,5000);
        clearRoute(); p.update("正在查找最后一站附近的停车场…");
        JSONArray rows = search("停车场", points.getJSONArray(points.length()-1), radius, r.getInt("limit"));
        synchronized(this) { parking = obj("candidates", rows, "radius", radius, "summary", "找到 " + rows.length() + " 个停车场；不提供实时空位信息。"); }
    }
    void planRoute(JSONObject data, Progress p) throws Exception {
        JSONObject r = require(data); JSONArray points = routePoints(r);
        String mode = data.optString("mode",r.getString("travel_mode"));
        if (!java.util.Arrays.asList("walking","cycling","driving").contains(mode)) throw new UserError("请选择步行、骑行或驾车。");
        JSONObject chosen = null;
        synchronized(this) {
            route = routeParking = null;
            if (!data.isNull("parking_index")) {
                if (parking==null) throw new UserError("请先查找停车场。");
                JSONArray candidates = parking.getJSONArray("candidates");
                chosen = copy(candidates.getJSONObject(index(data,"parking_index",candidates.length())));
                points.put(points.length()-1,point(chosen.getDouble("longitude"),chosen.getDouble("latitude"))); mode = "driving";
            }
        }
        JSONArray legs = new JSONArray(), line = new JSONArray(); double totalDistance=0,totalDuration=0;
        for (int i=1;i<points.length();i++) {
            p.update("正在规划第 " + i + " 段道路路线…");
            JSONObject params = amapParameters();
            params.put("origin", coordinateString(toGCJ(points.getJSONArray(i-1))));
            params.put("destination", coordinateString(toGCJ(points.getJSONArray(i))));
            boolean cycling = mode.equals("cycling");
            if (!cycling) params.put("extensions", "all");
            String url = cycling?"https://restapi.amap.com/v4/direction/bicycling":"https://restapi.amap.com/v3/direction/"+mode;
            JSONObject response = http.get(url,params); checkAmap(response,cycling);
            JSONObject container = response.optJSONObject(cycling?"data":"route");
            JSONArray paths = container==null?null:container.optJSONArray("paths");
            if (paths==null || paths.length()==0) throw new UserError("未找到可行路线，请更换地点或出行方式。");
            JSONObject path = paths.getJSONObject(0);
            double d=Double.parseDouble(path.getString("distance")), t=Double.parseDouble(path.getString("duration"));
            if (!Double.isFinite(d)||!Double.isFinite(t)||d<0||t<0) throw new UserError("路线距离或时间无效。");
            JSONArray steps = path.optJSONArray("steps"), instructions = new JSONArray(); int count = 0;
            if (steps!=null) for (int n=0;n<steps.length();n++) {
                JSONObject step = steps.getJSONObject(n); String instruction=step.optString("instruction").trim();
                if (!instruction.isEmpty()) instructions.put(instruction);
                for (String pair:step.optString("polyline").split(";")) {
                    try { line.put(toWGS(parseCoordinate(pair))); count++; } catch (Exception ignored) { }
                }
            }
            if (count<2) throw new UserError("道路路线数据不完整，请重试。");
            legs.put(obj("distance_m",d,"duration_s",t,"instructions",instructions)); totalDistance+=d; totalDuration+=t;
        }
        synchronized(this) {
            route = obj("coordinates",line,"legs",legs,"distance_m",totalDistance,"duration_s",totalDuration,
                "travel_mode",mode,"provider","高德地图","language","zh-CN","instruction_language","zh-CN","instruction_source","高德地图");
            routeParking = chosen;
        }
    }
    synchronized String csv(JSONObject data) throws Exception {
        JSONObject r = require(data); StringBuilder csv = new StringBuilder("\ufeff站点,名称,类别,经度,纬度\r\n");
        JSONArray stops=r.getJSONArray("stops");
        for(int i=0;i<stops.length();i++) {
            JSONObject s=stops.getJSONObject(i); if(s.isNull("selected_index")) continue;
            JSONObject row=s.getJSONArray("candidates").getJSONObject(s.getInt("selected_index"));
            csv.append(i+1);
            for(String f:java.util.Arrays.asList("name","category","longitude","latitude")) csv.append(',').append(csvCell(row.optString(f)));
            csv.append("\r\n");
        }
        return csv.toString();
    }
    static String csvCell(String s) {
        if(s.replaceFirst("^\\s+", "").matches("^[=+@\\-].*")) s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }
    static JSONArray parseCoordinate(String pair) throws Exception {
        String[] xy=pair.split(","); if(xy.length!=2) throw new UserError("坐标无效。");
        return coordinates(point(Double.parseDouble(xy[0]),Double.parseDouble(xy[1])));
    }
    static String coordinateString(JSONArray p) throws Exception { return String.format(Locale.ROOT,"%.8f,%.8f",p.getDouble(0),p.getDouble(1)); }
    static double distance(JSONArray a, JSONArray b) throws Exception {
        double dy=Math.toRadians(b.getDouble(1)-a.getDouble(1)), dx=Math.toRadians(b.getDouble(0)-a.getDouble(0));
        double h=Math.pow(Math.sin(dy/2),2)+Math.cos(Math.toRadians(a.getDouble(1)))*Math.cos(Math.toRadians(b.getDouble(1)))*Math.pow(Math.sin(dx/2),2);
        return 6371008.8*2*Math.asin(Math.sqrt(Math.max(0,Math.min(1,h))));
    }
    static JSONArray toGCJ(JSONArray p) throws Exception {
        double x=p.getDouble(0),y=p.getDouble(1); if(x<=73.66||x>=135.05||y<=3.86||y>=53.55) return point(x,y);
        double a=x-105,b=y-35;
        double dy=-100+2*a+3*b+.2*b*b+.1*a*b+.2*Math.sqrt(Math.abs(a));
        dy+=(20*Math.sin(6*a*Math.PI)+20*Math.sin(2*a*Math.PI))*2/3;
        dy+=(20*Math.sin(b*Math.PI)+40*Math.sin(b/3*Math.PI))*2/3;
        dy+=(160*Math.sin(b/12*Math.PI)+320*Math.sin(b*Math.PI/30))*2/3;
        double dx=300+a+2*b+.1*a*a+.1*a*b+.1*Math.sqrt(Math.abs(a));
        dx+=(20*Math.sin(6*a*Math.PI)+20*Math.sin(2*a*Math.PI))*2/3;
        dx+=(20*Math.sin(a*Math.PI)+40*Math.sin(a/3*Math.PI))*2/3;
        dx+=(150*Math.sin(a/12*Math.PI)+300*Math.sin(a/30*Math.PI))*2/3;
        double r=y/180*Math.PI,m=1-.00669342162296594323*Math.sin(r)*Math.sin(r),root=Math.sqrt(m);
        return point(x+dx*180/(6378245/root*Math.cos(r)*Math.PI),y+dy*180/((6378245*(1-.00669342162296594323))/(m*root)*Math.PI));
    }
    static JSONArray toWGS(JSONArray p) throws Exception {
        JSONArray out=point(p.getDouble(0),p.getDouble(1));
        for(int i=0;i<5;i++){ JSONArray c=toGCJ(out); out=point(out.getDouble(0)+p.getDouble(0)-c.getDouble(0),out.getDouble(1)+p.getDouble(1)-c.getDouble(1)); }
        return out;
    }
}
