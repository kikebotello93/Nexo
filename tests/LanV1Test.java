package local.adb.manager;

import org.json.*;
import java.util.*;

public final class LanV1Test {
    public static void main(String[] args) throws Exception {
        List<JSONObject> events = new ArrayList<>();
        LanV1.Device pc = new LanV1.Device("pc01", "PC", LanV1.Platform.WINDOWS,
                true, LanV1.State.AVAILABLE, "input");
        LanV1.Session stream = new LanV1.Session(pc, "s42", events::add);
        stream.send("pointer.move", "dx", 12, "dy", -4);
        stream.send("keyboard.text", "text", "Mañana, café");
        stream.send("input.releaseAll");
        for (int seconds : new int[]{15,30,45,60}) stream.send("recording.start","seconds",seconds);
        for (int i=0; i<events.size(); i++) {
            JSONObject msg = LanV1.parse(events.get(i).toString());
            if (msg.getLong("seq")!=i+1 || !"pc01".equals(msg.getString("target"))
                    || !"s42".equals(msg.getString("session"))) throw new AssertionError(msg);
        }
        if (!"Mañana, café".equals(events.get(1).getJSONObject("payload").getString("text")))
            throw new AssertionError("Unicode");
        for (Object[] bad : new Object[][]{{"v",2},{"seq",0},{"target",""},{"type","shell.run"},
                {"payload","invalid"},{"session",false}}) {
            JSONObject msg = new JSONObject(events.get(0).toString()).put((String)bad[0],bad[1]);
            try { LanV1.parse(msg.toString()); throw new AssertionError(msg); }
            catch (JSONException expected) { }
        }
        try { stream.send("recording.start","seconds",35); throw new AssertionError("35 s"); }
        catch (IllegalArgumentException expected) { }
        if (events.size()!=7) throw new AssertionError("Event count");
        for (String type : new String[]{"session.open","heartbeat","session.close"}) {
            stream.send(type);
            JSONObject msg=LanV1.parse(events.get(events.size()-1).toString());
            if (!type.equals(msg.getString("type")) || msg.getLong("seq")!=events.size())
                throw new AssertionError(type);
        }
        System.out.println("LAN v1 OK");
    }
}
