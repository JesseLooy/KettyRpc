package org.nettyrpc.netty.client;

import org.common.utils.RpcResponse;
import org.nettyrpc.netty.codec.RpcFrameDecoder;
import org.nettyrpc.netty.codec.RpcProtocol;

public class RpcResponseDecoder extends RpcFrameDecoder<RpcResponse> {
    public RpcResponseDecoder() {
        super(RpcResponse.class, RpcProtocol.RESPONSE);
    }
}
