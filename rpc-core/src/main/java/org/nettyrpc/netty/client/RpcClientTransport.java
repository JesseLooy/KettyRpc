package org.nettyrpc.netty.client;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import org.nettyrpc.scan.client.utensil.NettyAdapterFactory;
import org.springframework.beans.factory.DisposableBean;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RpcClientTransport implements DisposableBean {
    private final EventLoopGroup eventLoopGroup;
    private final Bootstrap bootstrap;
    private final ConcurrentMap<String, CompletableFuture<Channel>> connections = new ConcurrentHashMap<>();
    private final DefaultChannelGroup channels = new DefaultChannelGroup(ImmediateEventExecutor.INSTANCE, true);
    private final AtomicBoolean closed = new AtomicBoolean();

    public RpcClientTransport() {
        this(NettyAdapterFactory.getAdapter().createEventLoopGroup(8), new Bootstrap());
    }

    RpcClientTransport(EventLoopGroup eventLoopGroup, Bootstrap bootstrap) {
        this.eventLoopGroup = eventLoopGroup;
        this.bootstrap = bootstrap.group(eventLoopGroup)
                .channel(NioSocketChannel.class)
                .option(ChannelOption.SO_KEEPALIVE, true)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel channel) {
                        channel.pipeline().addLast(
                                new RpcRequestEncoder(), new RpcResponseDecoder(), new RpcSendRequest());
                    }
                });
    }

    public Channel getChannel(String address) {
        // A cached channel may close while a caller is retrieving it. Try one replacement before failing.
        for (int attempt = 0; attempt < 2 && !closed.get(); attempt++) {
            CompletableFuture<Channel> connection = connectionFor(address);
            try {
                Channel channel = connection.get();
                if (channel.isActive() && !closed.get()) {
                    return channel;
                }
                connections.remove(address, connection);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while connecting to RPC server " + address, e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("Could not connect to RPC server " + address, e.getCause());
            }
        }
        if (closed.get()) {
            throw new IllegalStateException("RPC client transport is closed");
        }
        throw new IllegalStateException("RPC connection to " + address + " closed before use");
    }

    private CompletableFuture<Channel> connectionFor(String address) {
        CompletableFuture<Channel> existing = connections.get(address);
        if (existing != null) {
            return existing;
        }

        CompletableFuture<Channel> pending = new CompletableFuture<>();
        existing = connections.putIfAbsent(address, pending);
        if (existing != null) {
            return existing;
        }

        // Publish the future before connecting so callers for this address share the attempt.
        try {
            if (closed.get()) {
                throw new IllegalStateException("RPC client transport is closed");
            }
            int separator = address.lastIndexOf(':');
            if (separator <= 0 || separator == address.length() - 1) {
                throw new IllegalArgumentException("RPC server address must include a host and port: " + address);
            }
            String host = address.substring(0, separator);
            int port = Integer.parseInt(address.substring(separator + 1));
            ChannelFuture connect = bootstrap.connect(host, port);
            Channel channel = connect.channel();
            channels.add(channel);
            connect.addListener(result -> {
                if (result.isSuccess()) {
                    channel.closeFuture().addListener(done -> connections.remove(address, pending));
                    pending.complete(channel);
                } else {
                    channel.close();
                    failConnection(address, pending, result.cause());
                }
            });
        } catch (RuntimeException e) {
            failConnection(address, pending, e);
        }
        return pending;
    }

    private void failConnection(String address, CompletableFuture<Channel> pending, Throwable cause) {
        connections.remove(address, pending);
        pending.completeExceptionally(cause);
    }

    @Override
    public void destroy() {
        if (closed.compareAndSet(false, true)) {
            connections.forEach((address, pending) ->
                    pending.completeExceptionally(new IllegalStateException("RPC client transport is closed")));
            connections.clear();
            channels.close();
            eventLoopGroup.shutdownGracefully();
        }
    }
}
