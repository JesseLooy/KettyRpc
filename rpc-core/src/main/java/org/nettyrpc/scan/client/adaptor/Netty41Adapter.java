package org.nettyrpc.scan.client.adaptor;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;

public class Netty41Adapter implements NettyAdapter {

    @Override
    public EventLoopGroup createEventLoopGroup(int threads) {
        return new NioEventLoopGroup(threads);
    }

    @Override
    public String version() {
        return "4.1";
    }
}