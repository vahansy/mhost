package io.mhost.engine;

import org.json.JSONObject;

/** 引擎统一入口（mock 与 proot 共用协议）。 */
interface Agent {

    void hello(String id);

    void handle(String id, String method, JSONObject params);

    void result(String id, JSONObject result);

    void error(String id, String code, String message);
}