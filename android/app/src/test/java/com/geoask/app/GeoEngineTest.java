package com.geoask.app;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;

public class GeoEngineTest {
    static class Fake implements GeoEngine.Transport {
        String content="{\"stops\":[{\"intent\":\"咖啡\",\"modifiers\":[]},{\"intent\":\"健身\",\"modifiers\":[]}],\"travel_mode\":\"cycling\"}";
        List<JSONObject> searches=new ArrayList<>(); List<String> routes=new ArrayList<>();
        JSONObject posted; boolean brokenGeometry;
        public JSONObject post(String url,String key,JSONObject body) throws Exception {
            assertEquals("https://api.deepseek.com/chat/completions",url);assertEquals("test-llm",key);posted=body;
            return GeoEngine.obj("choices",new JSONArray().put(GeoEngine.obj("finish_reason","stop","message",GeoEngine.obj("content",content))));
        }
        public JSONObject get(String url,JSONObject params) throws Exception {
            assertEquals("test-amap",params.getString("key"));
            if(url.contains("place/text")) {
                searches.add(new JSONObject(params.toString()));
                String q=params.getString("keywords");
                JSONArray pois=new JSONArray().put(GeoEngine.obj("name",q+"一店","location","116.47,39.93","type",q))
                    .put(GeoEngine.obj("name",q+"二店","location","116.49,39.95","type",q));
                return GeoEngine.obj("status","1","count","2","pois",pois);
            }
            routes.add(url);
            JSONObject path=GeoEngine.obj("distance","900","duration","300","steps",new JSONArray().put(GeoEngine.obj("instruction","沿道路前行","polyline",brokenGeometry?"":"116.47,39.93;116.49,39.95")));
            boolean cycling=url.contains("bicycling");
            return GeoEngine.obj(cycling?"errcode":"status",cycling?"0":"1",cycling?"data":"route",GeoEngine.obj("paths",new JSONArray().put(path)));
        }
    }
    GeoEngine engine(Fake fake) throws Exception {GeoEngine e=new GeoEngine(fake,"system prompt");e.apiKey="test-llm";e.amapKey="test-amap";return e;}
    JSONObject query() throws Exception {return GeoEngine.obj("query","先喝咖啡，再去健身","center",GeoEngine.point(116.46,39.92),"radius",1000,"limit",10,"dry_run",false);}
    JSONObject r(GeoEngine e) throws Exception {return e.state().getJSONObject("result");}
    void run(GeoEngine e,String action,JSONObject body) throws Exception {e.perform(action,body,message->{});}
    @Test public void sequentialSearchUsesPreviousSelectedLocation() throws Exception {
        Fake f=new Fake();GeoEngine e=engine(f);run(e,"query",query());
        assertEquals(2,f.searches.size());assertEquals("cycling",r(e).getString("travel_mode"));
        assertEquals("116.47000000,39.93000000",f.searches.get(1).getString("location"));
        assertEquals(0,r(e).getJSONArray("stops").getJSONObject(0).getInt("selected_index"));
        assertEquals(2,f.posted.getJSONArray("messages").length());
    }
    @Test public void namedDestinationBlocksFollowingStopUntilConfirmation() throws Exception {
        Fake f=new Fake();f.content="{\"stops\":[{\"intent\":\"参观\",\"place_name\":\"鸟巢\"},{\"intent\":\"咖啡\"}],\"travel_mode\":\"walking\"}";
        GeoEngine e=engine(f);run(e,"query",query());
        assertEquals(1,f.searches.size());assertEquals(50000,f.searches.get(0).getInt("radius"));
        JSONArray stops=r(e).getJSONArray("stops");assertTrue(stops.getJSONObject(0).isNull("selected_index"));
        assertEquals(0,stops.getJSONObject(1).getJSONArray("candidates").length());
        String old=r(e).getString("id");run(e,"select",GeoEngine.obj("result_id",old,"stop",0,"index",1));
        assertEquals(2,f.searches.size());assertEquals("116.49000000,39.95000000",f.searches.get(1).getString("location"));
        assertNotEquals(old,r(e).getString("id"));
    }
    @Test public void reselectInvalidatesExistingRouteAndRequeriesFollowingStop() throws Exception {
        Fake f=new Fake();GeoEngine e=engine(f);run(e,"query",query());
        run(e,"route",GeoEngine.obj("result_id",r(e).getString("id"),"mode","walking"));assertFalse(e.state().isNull("route"));
        run(e,"select",GeoEngine.obj("result_id",r(e).getString("id"),"stop",0,"index",1));
        assertTrue(e.state().isNull("route"));assertEquals(3,f.searches.size());
    }
    @Test public void previewDoesNotSearchOrRoute() throws Exception {
        Fake f=new Fake();GeoEngine e=engine(f);run(e,"query",query().put("dry_run",true));assertEquals(0,f.searches.size());
        assertThrows(GeoEngine.UserError.class,()->run(e,"route",GeoEngine.obj("result_id",r(e).getString("id"),"mode","walking")));
    }
    @Test public void staleResultIdIsRejected() throws Exception {
        GeoEngine e=engine(new Fake());run(e,"query",query());
        assertThrows(GeoEngine.UserError.class,()->run(e,"select",GeoEngine.obj("result_id","old","stop",0,"index",0)));
    }
    @Test public void allTravelModesUseProperEndpointsAndRealGeometry() throws Exception {
        for(String mode:List.of("walking","cycling","driving")){
            Fake f=new Fake();GeoEngine e=engine(f);run(e,"query",query());run(e,"route",GeoEngine.obj("result_id",r(e).getString("id"),"mode",mode));
            JSONObject route=e.state().getJSONObject("route");assertEquals(1800,route.getDouble("distance_m"),.001);
            assertEquals(600,route.getDouble("duration_s"),.001);assertEquals(2,route.getJSONArray("legs").length());
            assertEquals(4,route.getJSONArray("coordinates").length());assertTrue(f.routes.get(0).endsWith(mode.equals("cycling")?"bicycling":mode));
        }
    }
    @Test public void parkingReplacesOnlyFinalDestinationAndUsesDriving() throws Exception {
        Fake f=new Fake();GeoEngine e=engine(f);run(e,"query",query());
        run(e,"parking",GeoEngine.obj("result_id",r(e).getString("id"),"radius",500));
        assertEquals("停车场",f.searches.get(2).getString("keywords"));
        run(e,"route",GeoEngine.obj("result_id",r(e).getString("id"),"mode","cycling","parking_index",1));
        assertEquals("driving",e.state().getJSONObject("route").getString("travel_mode"));
        assertEquals("停车场二店",e.state().getJSONObject("route_parking").getString("name"));
    }
    @Test public void missingGeometryNeverBecomesStraightLineRoute() throws Exception {
        Fake f=new Fake();f.brokenGeometry=true;GeoEngine e=engine(f);run(e,"query",query());
        assertThrows(GeoEngine.UserError.class,()->run(e,"route",GeoEngine.obj("result_id",r(e).getString("id"),"mode","walking")));
        assertTrue(e.state().isNull("route"));
    }
    @Test public void rejectTooManyStopsAndModelInventedCoordinates() throws Exception {
        Fake f=new Fake();GeoEngine e=engine(f);
        f.content="{\"stops\":[{\"intent\":\"咖啡\",\"longitude\":116}],\"travel_mode\":\"walking\"}";
        assertThrows(GeoEngine.UserError.class,()->run(e,"query",query()));assertEquals(0,f.searches.size());
        JSONArray stops=new JSONArray();for(int i=0;i<7;i++)stops.put(GeoEngine.obj("intent","咖啡"));
        f.content=GeoEngine.obj("stops",stops,"travel_mode","walking").toString();
        assertThrows(GeoEngine.UserError.class,()->run(e,"query",query()));
    }
    @Test public void coordinatesRoundTripAndOutsideChinaUnchanged() throws Exception {
        JSONArray wgs=GeoEngine.point(116.46,39.92),back=GeoEngine.toWGS(GeoEngine.toGCJ(wgs));
        assertTrue(GeoEngine.distance(wgs,back)<.1);
        JSONArray paris=GeoEngine.point(2.35,48.86);assertEquals(paris.toString(),GeoEngine.toGCJ(paris).toString());
    }
    @Test public void endpointChangeClearsOldKeyAndSnapshotsNeverContainSecrets() throws Exception {
        GeoEngine e=engine(new Fake());JSONObject llm=new JSONObject(e.llm.toString()).put("base_url","https://example.com/v1");
        e.settings(GeoEngine.obj("llm",llm,"remember",false));assertEquals("",e.apiKey);
        String snapshot=e.config().toString()+e.state().toString();assertFalse(snapshot.contains("test-amap"));assertFalse(snapshot.contains("test-llm"));
        assertThrows(GeoEngine.UserError.class,()->GeoEngine.validateEndpoint("http://example.com"));
        assertThrows(GeoEngine.UserError.class,()->GeoEngine.validateEndpoint("https://user:pass@example.com"));
    }
    @Test public void structuredOutputUsesStrictSchema() throws Exception {
        Fake f=new Fake();GeoEngine e=engine(f);e.llm.put("response_format","structured");run(e,"query",query());
        JSONObject format=f.posted.getJSONObject("response_format");assertEquals("json_schema",format.getString("type"));
        assertTrue(format.getJSONObject("json_schema").getBoolean("strict"));
    }
    @Test public void csvEscapesFormulasAndQuotes() {
        assertEquals("\"'=SUM(A1)\"",GeoEngine.csvCell("=SUM(A1)"));
        assertEquals("\"a\"\"b,c\"",GeoEngine.csvCell("a\"b,c"));
    }
    @Test public void equivalentEndpointKeepsKeyAndUnclearIntentIsNotSearched() throws Exception {
        GeoEngine e=engine(new Fake());
        JSONObject llm=new JSONObject(e.llm.toString()).put("base_url","https://api.deepseek.com/");
        e.settings(GeoEngine.obj("llm",llm,"remember",false));
        assertEquals("test-llm",e.apiKey);
        assertNotEquals(GeoEngine.nameKey("星巴克-国贸"),GeoEngine.nameKey("星巴克国贸"));
        Fake f=new Fake();
        f.content="{\"stops\":[{\"intent\":\"未知\",\"modifiers\":[]}],\"travel_mode\":\"walking\"}";
        GeoEngine named=engine(f);
        assertThrows(GeoEngine.UserError.class,()->run(named,"query",query()));
        assertEquals(0,f.searches.size());
        f.content="{\"stops\":[{\"intent\":\"未知\",\"modifiers\":[],\"place_name\":\"鸟巢\"}],\"travel_mode\":\"walking\"}";
        run(named,"query",query());
        assertEquals(1,f.searches.size());
    }
    @Test public void invalidCoordinatesAndSelectionAreRejected() throws Exception {
        GeoEngine e=engine(new Fake());
        assertThrows(GeoEngine.UserError.class,()->run(e,"query",query().put("center",GeoEngine.point(999,39))));
        run(e,"query",query());
        assertThrows(GeoEngine.UserError.class,()->run(e,"select",GeoEngine.obj("result_id",r(e).getString("id"),"stop",0,"index",.5)));
    }
}
