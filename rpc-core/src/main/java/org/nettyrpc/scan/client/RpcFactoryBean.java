package org.nettyrpc.scan.client;

import io.netty.channel.Channel;
import org.common.constant.Constant;
import org.jspecify.annotations.Nullable;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;
import org.nettyrpc.netty.client.RemoteRpcException;
import org.nettyrpc.netty.client.RpcSendRequest;
import org.nettyrpc.scan.client.utensil.NacosServiceAddress;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class RpcFactoryBean implements FactoryBean, EnvironmentAware {
    private Class interfaceClass;
    private RpcRequest oldRpcRequest;
    private long timeout;
    private NacosServiceAddress nacosServiceAddress;
    private Environment environment;
    public RpcFactoryBean(NacosServiceAddress nacosServiceAddress, RpcRequest rpcRequest, Class interfaceClass,long timeout) {
        this.nacosServiceAddress = nacosServiceAddress;
        this.oldRpcRequest = rpcRequest;
        this.interfaceClass = interfaceClass;
        this.timeout = timeout;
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


                        Channel channel = RpcClientScannerRegistrar.startClient(nacosServiceAddress.getAddress(
                                environment.getProperty(
                                        "nacos.addr",
                                        String.class,
                                        "127.0.0.1:8848"
                                ),
                                rpcRequest.getGroup() + '-' + rpcRequest.getVersion() + '-' +
                                interfaceClass.getName()));
                        rpcRequest.setRequestId(String.valueOf(Constant.requestID.getAndIncrement()));
                        rpcRequest.setArgs(args);
                        rpcRequest.setMethodName(method.getName());
                        rpcRequest.setServiceName(interfaceClass.getName());
                        rpcRequest.setParameterTypes(method.getParameterTypes());

                        CompletableFuture<RpcResponse> future = new CompletableFuture<>();
                        RpcSendRequest.responseMap.put(rpcRequest.getRequestId(), future);
                        // 一定要先 put，再发送
                        channel.writeAndFlush(rpcRequest);
                        try {
                            RpcResponse response =
                                    future.get(timeout, TimeUnit.MILLISECONDS);
                            if (!response.isSuccess()) {
                                throw new RemoteRpcException(rpcRequest.getRequestId(), response.getErrorMessage());
                            }
                            return response.getData();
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

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }
}
