package org.nettyrpc.scan.client;

import io.netty.channel.Channel;
import org.common.constant.Constant;
import org.jspecify.annotations.Nullable;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;
import org.nettyrpc.netty.client.RemoteRpcException;
import org.nettyrpc.netty.client.RpcClientTransport;
import org.nettyrpc.netty.client.RpcSendRequest;
import org.nettyrpc.scan.client.utensil.NacosServiceAddress;
import org.springframework.beans.factory.FactoryBean;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class RpcFactoryBean implements FactoryBean {
    private Class interfaceClass;
    private RpcRequest oldRpcRequest;
    private long timeout;
    private NacosServiceAddress nacosServiceAddress;
    private final RpcClientTransport transport;
    public RpcFactoryBean(NacosServiceAddress nacosServiceAddress, RpcRequest rpcRequest, Class interfaceClass,
                          long timeout, RpcClientTransport transport) {
        this.nacosServiceAddress = nacosServiceAddress;
        this.oldRpcRequest = rpcRequest;
        this.interfaceClass = interfaceClass;
        this.timeout = timeout;
        this.transport = transport;
    }

    @Override
    public @Nullable Object getObject() {
        return Proxy.newProxyInstance(
                interfaceClass.getClassLoader(),
                new Class[] { interfaceClass },
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {

                        // System.out.println("Netty 发送请求代理，并且等待结果的返回");

                        RpcRequest rpcRequest = new RpcRequest("","",null,null,oldRpcRequest.getGroup(), oldRpcRequest.getVersion());


                        String serviceName = rpcRequest.getGroup() + '-' + rpcRequest.getVersion() + '-'
                                + interfaceClass.getName();
                        Channel channel = transport.getChannel(nacosServiceAddress.getAddress(serviceName));
                        rpcRequest.setRequestId(String.valueOf(Constant.requestID.getAndIncrement()));
                        rpcRequest.setArgs(args);
                        rpcRequest.setMethodName(method.getName());
                        rpcRequest.setServiceName(interfaceClass.getName());
                        rpcRequest.setParameterTypes(method.getParameterTypes());

                        CompletableFuture<RpcResponse> future = new CompletableFuture<>();
                        RpcSendRequest.responseMap.put(rpcRequest.getRequestId(), future);
                        // 一定要先 put，再发送
                        try {
                            channel.writeAndFlush(rpcRequest).addListener(write -> {
                                // 发送失败直接写异常就行，不用超时等待了
                                if (!write.isSuccess()) {
                                    future.completeExceptionally(write.cause());
                                }
                            });
                            RpcResponse response =
                                    future.get(timeout, TimeUnit.MILLISECONDS);
                            if (!response.isSuccess()) {
                                throw new RemoteRpcException(rpcRequest.getRequestId(), response.getErrorMessage());
                            }
                            return response.getData();
                        } catch (ExecutionException e) {
                            throw new IllegalStateException(
                                    "RPC request could not be sent, requestId=" + rpcRequest.getRequestId(),
                                    e.getCause()
                            );
                        } catch (TimeoutException e) {
                            throw new RuntimeException(
                                    "RPC request timeout, requestId=" + rpcRequest.getRequestId(),
                                    e
                            );
                        } finally {
                            RpcSendRequest.responseMap.remove(rpcRequest.getRequestId(), future);
                        }
                    }
                }
        );
    }

    @Override
    public @Nullable Class<?> getObjectType() {
        return interfaceClass;
    }

}
