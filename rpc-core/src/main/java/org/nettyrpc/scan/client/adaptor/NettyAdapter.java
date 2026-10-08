package org.nettyrpc.scan.client.adaptor;

import io.netty.channel.EventLoopGroup;

public interface NettyAdapter {

    EventLoopGroup createEventLoopGroup(int threads);

    String version();
}