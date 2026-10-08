package org.nettyrpc.scan.client.adaptor;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;

public class Netty42Adapter implements NettyAdapter {

    @Override
    public EventLoopGroup createEventLoopGroup(int threads) {

        return new MultiThreadIoEventLoopGroup(
                threads,
                NioIoHandler.newFactory()
        );
    }

    @Override
    public String version() {
        return "4.2";
    }
}