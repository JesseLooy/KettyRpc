package org.nettyrpc.netty.server;

import org.common.utils.RpcResponse;
import org.nettyrpc.netty.codec.RpcFrameEncoder;
import org.nettyrpc.netty.codec.RpcProtocol;

public class RpcResponseEncoder extends RpcFrameEncoder<RpcResponse> {
    public RpcResponseEncoder() {
        super(RpcResponse.class, RpcProtocol.RESPONSE);
    }
}
