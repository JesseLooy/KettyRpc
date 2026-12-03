package org.nettyrpc.netty.client;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultChannelId;
import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.nettyrpc.annotation.client.EnableKettyRpcCli;
import org.nettyrpc.annotation.client.KettyRpcClass;
import org.nettyrpc.annotation.client.KettyRpcRef;
import org.nettyrpc.scan.client.utensil.NettyAdapterFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

class RpcClientTransportTest {
    private static final String FIRST = "127.0.0.1:19001";
    private static final String SECOND = "127.0.0.1:19002";

    private final ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor();
    private final ControlledBootstrap bootstrap = new ControlledBootstrap();
    private final EventLoopGroup eventLoops = NettyAdapterFactory.getAdapter().createEventLoopGroup(1);
    private final RpcClientTransport transport = new RpcClientTransport(eventLoops, bootstrap);

    @AfterEach
    void stopTransport() {
        transport.destroy();
        callers.shutdownNow();
    }

    @Test
    void callersForSameAddressShareAnAttemptWhileOtherAddressesCanConnect() throws Exception {
        Future<Channel> first = callers.submit(() -> transport.getChannel(FIRST));
        ChannelPromise firstAttempt = expectAttempt(19001);

        var started = new CountDownLatch(1);
        Future<Channel> sameAddress = callers.submit(() -> {
            started.countDown();
            return transport.getChannel(FIRST);
        });
        assertTrue(started.await(3, SECONDS));
        Future<Channel> otherAddress = callers.submit(() -> transport.getChannel(SECOND));
        ChannelPromise otherAttempt = expectAttempt(19002);
        otherAttempt.setSuccess();

        assertSame(otherAttempt.channel(), otherAddress.get(3, SECONDS));
        assertFalse(first.isDone());
        assertFalse(sameAddress.isDone());

        firstAttempt.setSuccess();
        assertSame(firstAttempt.channel(), first.get(3, SECONDS));
        assertSame(firstAttempt.channel(), sameAddress.get(3, SECONDS));
        assertSame(firstAttempt.channel(), transport.getChannel(FIRST));
        assertTrue(bootstrap.attempts.isEmpty());
        assertSame(eventLoops, bootstrap.config().group());
    }

    @Test
    void closedChannelIsReplacedOnTheSameAddress() throws Exception {
        Future<Channel> first = callers.submit(() -> transport.getChannel(FIRST));
        ChannelPromise initial = expectAttempt(19001);
        initial.setSuccess();
        Channel oldChannel = first.get(3, SECONDS);
        oldChannel.close().sync();

        Future<Channel> second = callers.submit(() -> transport.getChannel(FIRST));
        ChannelPromise replacement = expectAttempt(19001);
        replacement.setSuccess();
        assertNotSame(oldChannel, second.get(3, SECONDS));
        assertSame(replacement.channel(), transport.getChannel(FIRST));
    }

    @Test
    void failedAttemptIsRemovedSoTheNextCallCanConnect() throws Exception {
        Future<Channel> first = callers.submit(() -> transport.getChannel(FIRST));
        var refusal = new ConnectException("test connection refused");
        expectAttempt(19001).setFailure(refusal);

        var error = assertThrows(ExecutionException.class, () -> first.get(3, SECONDS));
        assertSame(refusal, error.getCause().getCause());

        Future<Channel> retry = callers.submit(() -> transport.getChannel(FIRST));
        ChannelPromise replacement = expectAttempt(19001);
        replacement.setSuccess();
        assertSame(replacement.channel(), retry.get(3, SECONDS));
    }

    @Test
    void shutdownClosesChannelsAndReleasesWaitingCallers() throws Exception {
        Future<Channel> first = callers.submit(() -> transport.getChannel(FIRST));
        expectAttempt(19001).setSuccess();
        Channel connected = first.get(3, SECONDS);
        Future<Channel> second = callers.submit(() -> transport.getChannel(SECOND));
        ChannelPromise pending = expectAttempt(19002);

        transport.destroy();

        assertFalse(connected.isOpen());
        var error = assertThrows(ExecutionException.class, () -> second.get(3, SECONDS));
        assertInstanceOf(IllegalStateException.class, error.getCause());
        assertFalse(pending.channel().isOpen());
        assertThrows(IllegalStateException.class, () -> transport.getChannel(FIRST));
        assertTrue(eventLoops.terminationFuture().await(5, SECONDS));
    }

    @Test
    void springCreatesTheTransportAndInjectsRpcProxies() {
        RpcClientTransport managed;
        try (var context = new AnnotationConfigApplicationContext(RpcClientConfig.class)) {
            managed = context.getBean(RpcClientTransport.class);
            var consumer = context.getBean(ExampleConsumer.class);
            assertTrue(Proxy.isProxyClass(consumer.first.getClass()));
            assertTrue(Proxy.isProxyClass(consumer.second.getClass()));
            assertSame(managed, context.getBean(RpcClientTransport.class));
        }
        var error = assertThrows(IllegalStateException.class, () -> managed.getChannel(FIRST));
        assertEquals("RPC client transport is closed", error.getMessage());
    }

    private ChannelPromise expectAttempt(int port) throws InterruptedException {
        Attempt attempt = bootstrap.attempts.poll(3, SECONDS);
        assertNotNull(attempt, "expected a connection attempt");
        assertEquals(port, attempt.port());
        return attempt.promise();
    }

    private record Attempt(int port, ChannelPromise promise) {
    }

    private static class ControlledBootstrap extends Bootstrap {
        private final BlockingQueue<Attempt> attempts = new LinkedBlockingQueue<>();

        @Override
        public ChannelFuture connect(String host, int port) {
            var channel = new EmbeddedChannel(DefaultChannelId.newInstance());
            var promise = new DefaultChannelPromise(channel, ImmediateEventExecutor.INSTANCE);
            attempts.add(new Attempt(port, promise));
            return promise;
        }
    }

    @EnableKettyRpcCli("org.nettyrpc.netty.client")
    static class RpcClientConfig {
    }

    interface ExampleService {
        String echo(String input);
    }

    @KettyRpcClass
    static class ExampleConsumer {
        @KettyRpcRef
        ExampleService first;

        @KettyRpcRef(version = "v2")
        ExampleService second;
    }
}
