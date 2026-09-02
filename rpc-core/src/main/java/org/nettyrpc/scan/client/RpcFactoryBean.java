package org.nettyrpc.scan.client;

import io.netty.channel.Channel;
import org.common.constant.Constant;
import org.jspecify.annotations.Nullable;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;
import org.nettyrpc.netty.client.RpcSendRequest;
import org.nettyrpc.scan.client.utensil.NacosServiceAddress;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

public class RpcFactoryBean implements FactoryBean, EnvironmentAware {
    private Class interfaceClass;
    private RpcRequest rpcRequest;
    private long deadline;
    private NacosServiceAddress nacosServiceAddress;
    private Environment environment;
    public RpcFactoryBean(NacosServiceAddress nacosServiceAddress, RpcRequest rpcRequest, Class interfaceClass,long deadline) {
        this.nacosServiceAddress = nacosServiceAddress;
        this.rpcRequest = rpcRequest;
        this.interfaceClass = interfaceClass;
        this.deadline = deadline;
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


                        Channel channel = RpcClientScannerRegistrar.startClient(nacosServiceAddress.getAddress(
                                environment.getProperty(
                                        "nacos.addr",
                                        String.class,
                                        "127.0.0.1:8848"
                                ),
                                interfaceClass.getName()));
                        rpcRequest.setRequestId(String.valueOf(Constant.requestID.getAndIncrement()));
                        rpcRequest.setArgs(args);
                        rpcRequest.setMethodName(method.getName());
                        rpcRequest.setServiceName(interfaceClass.getName());
                        channel.writeAndFlush(rpcRequest);
                        RpcResponse response = null;

                        long endTime = System.currentTimeMillis() + deadline;

                        while(response == null){

                            synchronized (RpcSendRequest.class) {
                                response = RpcSendRequest.responseMap.get(
                                        rpcRequest.getRequestId()
                                );
                                if (response != null) {
                                    break;
                                }
                                long remaining = endTime - System.currentTimeMillis();
                                if (remaining <= 0) {
                                    break;
                                }
                                RpcSendRequest.class.wait(remaining);
                            }


                            // rpcRequest.getRequestId()
                        }
                        if(response == null){ return null;}
                        return response.getData();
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
