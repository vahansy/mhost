package io.mhost.host;

import org.json.JSONObject;

/** 小工具：让 JSON 构造不吞异常。 */
public final class Json {

    private Json() {
    }

    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) {
                o.put(String.valueOf(kv[i]), kv[i + 1]);
            }
        } catch (Exception e) {
            throw new IllegalStateException("json build failed", e);
        }
        return o;
    }
}