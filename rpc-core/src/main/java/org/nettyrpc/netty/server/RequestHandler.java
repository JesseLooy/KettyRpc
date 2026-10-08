package org.nettyrpc.netty.server;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;
import org.nettyrpc.scan.server.RpcServerScannerRegistrar;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class RequestHandler extends SimpleChannelInboundHandler<RpcRequest> {

    private static final ExecutorService BUSINESS_POOL =
            new ThreadPoolExecutor(
                    8,
                    16,
                    60,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(1000)
            );

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, RpcRequest rpcRequest) throws Exception {

        BUSINESS_POOL.execute(()->{
            try{    
                RpcResponse resp = new RpcResponse();
                resp.setRequestId(rpcRequest.getRequestId());
                Set<String> serviceMap = RpcServerScannerRegistrar.serviceMap;
                Map<String, Object> service = RpcServerScannerRegistrar.service;

                String beanName = rpcRequest.getGroup() + '-' + rpcRequest.getVersion() + '-' + rpcRequest.getServiceName();
                if(serviceMap.contains(beanName)){

                    Object bean = service.get(beanName);
                    if(bean != null) {
                        Class<?> clazz = bean.getClass();
                        Method method = clazz.getMethod(
                                rpcRequest.getMethodName(),
                                rpcRequest.getParameterTypes()
                        );
                        // 动态执行这个方法，动态代理里面会发送请求返回对应的数据的
                        // 因为把Bean都给存到service 里面去了，所以直接从service里面取用即可
                        Object result = method.invoke(bean, rpcRequest.getArgs());
                        ctx.writeAndFlush(RpcResponse.success(rpcRequest.getRequestId(), result));
                        return;
                    }
                }
                ctx.writeAndFlush(RpcResponse.fail(rpcRequest.getRequestId(), "Method Not Found"));
            }catch (Exception e){
                ctx.writeAndFlush(
                        RpcResponse.fail(
                                rpcRequest.getRequestId(),
                                e.getMessage()
                        )
                );
            }
        });

    }
}
