package org.nettyrpc.netty.server;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.EncoderException;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Phaser;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@ChannelHandler.Sharable
public class RequestHandler extends SimpleChannelInboundHandler<RpcRequest> {
    private final Map<String, Object> services;
    private final ExecutorService businessPool = new ThreadPoolExecutor(
            8, 16, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(1000));
    private final Phaser inFlight = new Phaser(1);
    private boolean accepting = true;

    public RequestHandler(Map<String, Object> services) {
        this.services = Map.copyOf(services);
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, RpcRequest request) {
        String rejection = submit(ctx, request);
        if (rejection != null) {
            ctx.writeAndFlush(RpcResponse.fail(request.getRequestId(), rejection));
        }
    }

    private synchronized String submit(ChannelHandlerContext ctx, RpcRequest request) {
        if (!accepting) {
            return "RPC server is shutting down";
        }
        inFlight.register();
        try {
            businessPool.execute(() -> respond(ctx, invoke(request), true));
            return null;
        } catch (RejectedExecutionException e) {
            inFlight.arriveAndDeregister();
            return "RPC server is busy";
        }
    }

    private RpcResponse invoke(RpcRequest request) {
        String serviceName = request.getGroup() + '-' + request.getVersion() + '-' + request.getServiceName();
        Object bean = services.get(serviceName);
        if (bean == null) {
            return RpcResponse.fail(request.getRequestId(), "Method Not Found");
        }
        try {
            Method method = bean.getClass().getMethod(request.getMethodName(), request.getParameterTypes());
            return RpcResponse.success(request.getRequestId(), method.invoke(bean, request.getArgs()));
        } catch (Exception e) {
            return RpcResponse.fail(request.getRequestId(), e.getMessage());
        }
    }

    private void respond(ChannelHandlerContext ctx, RpcResponse response, boolean allowFallback) {
        try {
            ctx.writeAndFlush(response).addListener(write -> {
                if (allowFallback && write.cause() instanceof EncoderException) {
                    respond(ctx, RpcResponse.fail(response.getRequestId(), "RPC response could not be encoded"), false);
                } else {
                    inFlight.arriveAndDeregister();
                }
            });
        } catch (RuntimeException e) {
            inFlight.arriveAndDeregister();
            ctx.fireExceptionCaught(e);
        }
    }

    public boolean stopAndDrain(long timeoutMillis) {
        int phase;
        synchronized (this) {
            accepting = false;
            businessPool.shutdown();
            phase = inFlight.arriveAndDeregister();
        }

        try {
            // Keep child channels open until accepted requests have written their responses.
            inFlight.awaitAdvanceInterruptibly(phase, timeoutMillis, TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            // The shutdown deadline bounds how long existing requests may keep the server open.
        }
        businessPool.shutdownNow();
        return false;
    }
}
