package org.nettyrpc.netty.server;

import org.common.utils.RpcRequest;
import org.nettyrpc.netty.codec.RpcFrameDecoder;
import org.nettyrpc.netty.codec.RpcProtocol;

public class RpcRequestDecoder extends RpcFrameDecoder<RpcRequest> {
    public RpcRequestDecoder() {
        super(RpcRequest.class, RpcProtocol.REQUEST);
    }
}
