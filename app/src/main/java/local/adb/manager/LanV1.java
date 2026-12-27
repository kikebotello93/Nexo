package local.adb.manager;

import org.json.JSONException;
import org.json.JSONObject;
import java.util.*;

final class LanV1 {
    enum Platform { WINDOWS, MOBILE, TV }
    enum State { OFFLINE, AVAILABLE, CONNECTING, AUTH_REQUIRED, RECEIVER_OFF, RECONNECTING, UNREACHABLE }
    enum Channel { WSS_CONTROL, HTTPS_CONTENT }

    static final class Device {
        final String id, name;
        final Platform platform;
        final boolean paired;
        final State state;
        final Set<String> capabilities;

        Device(String id, String name, Platform platform, boolean paired, State state, String... capabilities) {
            this.id = required(id);
            this.name = required(name);
            this.platform = platform;
            this.paired = paired;
            this.state = state;
            this.capabilities = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(capabilities)));
        }
    }

    interface Sink { void accept(JSONObject message); }

    // One ordered control stream per target. File bytes travel separately via HTTPS.
    static final class Session {
        final Device target;
        private final String session;
        private final Sink sink;
        private long seq;

        Session(Device target, String session, Sink sink) {
            this.target = target;
            this.session = required(session);
            this.sink = sink;
        }

        synchronized void send(String type, Object... fields) {
            JSONObject payload = new JSONObject();
            if (fields.length % 2 != 0) throw new IllegalArgumentException("Incomplete payload");
            try {
                for (int i = 0; i < fields.length; i += 2)
                    payload.put((String) fields[i], fields[i + 1]);
                JSONObject msg = new JSONObject().put("v", 1).put("session", session)
                    .put("seq", seq + 1).put("target", target.id).put("type", type).put("payload", payload);
                validate(msg);
                seq++;
                sink.accept(msg);
            } catch (JSONException e) { throw new IllegalArgumentException(e); }
        }
    }

    private static String required(String value) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("Empty field");
        return value;
    }

    static JSONObject parse(String json) throws JSONException {
        JSONObject msg = new JSONObject(json);
        validate(msg);
        return msg;
    }

    // Envelope validation only. Each operation must check permissions at the receiver.
    private static void validate(JSONObject msg) throws JSONException {
        Object seq = msg.get("seq");
        if (!Integer.valueOf(1).equals(msg.get("v")) ||
                !(seq instanceof Integer || seq instanceof Long) || ((Number) seq).longValue() <= 0)
            throw new JSONException("Invalid version or sequence");
        for (String key : Arrays.asList("session", "target", "type"))
            if (!(msg.get(key) instanceof String) || msg.getString(key).trim().isEmpty())
                throw new JSONException(key);
        String type = msg.getString("type");
        if (!type.matches("session[.](open|close)|heartbeat|pointer[.](move|button|scroll)|keyboard[.](down|up|text|pin)|remote[.]key|clipboard[.](read|write)|input[.]releaseAll|(files|transfer|capture|recording|launcher)[.][a-zA-Z][a-zA-Z0-9]*"))
            throw new JSONException("Unknown operation");
        JSONObject payload = msg.getJSONObject("payload");
        if ("recording.start".equals(type) &&
                !Arrays.asList(15, 30, 45, 60).contains(payload.get("seconds")))
            throw new JSONException("Invalid duration");
    }
}
