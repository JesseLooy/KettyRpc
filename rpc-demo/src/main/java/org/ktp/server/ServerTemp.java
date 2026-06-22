package org.ktp.server;

import org.nettyrpc.annotation.server.KettyRpcService;

@KettyRpcService
public class ServerTemp implements Method1,Method2 {
    @Override
    public String insert() {
        return "华子的智商比智障高不了太多";
    }

    @Override
    public String method2() {
        return "我 method2";
    }
}
