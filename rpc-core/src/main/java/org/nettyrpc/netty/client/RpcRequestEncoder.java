package org.nettyrpc.netty.client;

import org.common.utils.RpcRequest;
import org.nettyrpc.netty.codec.RpcFrameEncoder;
import org.nettyrpc.netty.codec.RpcProtocol;

public class RpcRequestEncoder extends RpcFrameEncoder<RpcRequest> {
    public RpcRequestEncoder() {
        super(RpcRequest.class, RpcProtocol.REQUEST);
    }
}
