package org.nettyrpc.scan.client;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import org.nettyrpc.annotation.client.EnableKettyRpcCli;
import org.nettyrpc.annotation.client.KettyRpcClass;
import org.nettyrpc.annotation.client.KettyRpcRef;
import org.common.utils.RpcRequest;
import org.nettyrpc.netty.client.KettyRpcBeanPostProcessor;
import org.nettyrpc.netty.client.RpcRequestEncoder;
import org.nettyrpc.netty.client.RpcResponseDecoder;
import org.nettyrpc.netty.client.RpcSendRequest;
import org.nettyrpc.scan.client.utensil.NacosServiceAddress;
import org.nettyrpc.scan.client.utensil.NettyAdapterFactory;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.GenericBeanDefinition;
import org.springframework.context.ResourceLoaderAware;
import org.springframework.context.annotation.AnnotationBeanNameGenerator;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端需要注册两次BeanDefinition 是因为要代替@ComponentScan的作用
 * 把所有加了客户端的 KettyRpcClass 的都加入到Ioc容器里面。也就是不仅要
 * 把他们所有的加了 KettyRpcRef 注解的接口都加进去，都通过代理注册，并且
 * 本身这个类也要加入到Ioc容器里面
 */
public class RpcClientScannerRegistrar implements ImportBeanDefinitionRegistrar, ResourceLoaderAware {

    private ResourceLoader resourceLoader;
    public static ConcurrentHashMap<String, Channel> channels = new ConcurrentHashMap<>();

    // 用于生成最原始的BeanName
    private static final AnnotationBeanNameGenerator GENERATOR =
            new AnnotationBeanNameGenerator();
    @Override
    public void registerBeanDefinitions(AnnotationMetadata importingClassMetadata,
                                        BeanDefinitionRegistry registry) {


//        // 率先注册了 单例都完成之后的回调 no time  no time
//        BeanDefinitionBuilder builder =
//                BeanDefinitionBuilder.genericBeanDefinition(StartNerryClient.class); NTNT
//
//        registry.registerBeanDefinition("rpcClientInit", builder.getBeanDefinition());

        BeanDefinitionBuilder builder =
                BeanDefinitionBuilder.genericBeanDefinition(KettyRpcBeanPostProcessor.class);

        registry.registerBeanDefinition("kettyRpcBeanPostProcessor", builder.getBeanDefinition());
        Map<String, Object> attributes =
                importingClassMetadata.getAnnotationAttributes(EnableKettyRpcCli.class.getName());

        String[] basePackages = null;
        if (attributes != null) {
            basePackages = (String[]) attributes.get("basePackages");

        }

        if (basePackages == null || basePackages.length == 0) {
            String className = importingClassMetadata.getClassName();
            String basePackage = className.substring(0, className.lastIndexOf("."));
            basePackages = new String[]{basePackage};
        }

        // 1. 创建 Spring 提供的类路径扫描器
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);

        // 2. 告诉扫描器：只关心 @RpcService
        scanner.addIncludeFilter(new AnnotationTypeFilter(KettyRpcClass.class));

        if (resourceLoader != null) {
            scanner.setResourceLoader(resourceLoader);
        }


        Set<String> interfaceName = new HashSet<String>();
        // 3. 扫描指定包
        for (String basePackage : basePackages) {
            Set<BeanDefinition> beanDefinitions = scanner.findCandidateComponents(basePackage);

            for (BeanDefinition beanDefinition : beanDefinitions) {
                if (beanDefinition instanceof AnnotatedBeanDefinition abd) {

                    AnnotationMetadata metadata = abd.getMetadata();

                    if(metadata.getAnnotationAttributes(
                            KettyRpcClass.class.getName()
                    ) != null){
                        attributes = metadata.getAnnotationAttributes(KettyRpcClass.class.getName());
                    }
                }
                String className = beanDefinition.getBeanClassName();
                registry.registerBeanDefinition(GENERATOR.generateBeanName(beanDefinition, registry), beanDefinition);

                String groupParent = (String) attributes.get("group"), versionParent = (String) attributes.get("version");
                int timeout = (int) attributes.get("timeout");
                Class<?> clazz = null;
                try {
                    clazz = Class.forName(className);
                } catch (ClassNotFoundException e) {
                    throw new RuntimeException(e);
                }
                Field[] fields = clazz.getDeclaredFields();

                for (Field field : fields) {
                    field.setAccessible(true);
                    if(field.isAnnotationPresent(KettyRpcRef.class)){
                        String group = groupParent, version = versionParent;
                        KettyRpcRef annotation = field.getAnnotation(KettyRpcRef.class);
                        // 获取group和version
                        if(!annotation.group().isBlank()) group = annotation.group();
                        if(!annotation.version().isBlank())  version = annotation.version();
                        if(annotation.timeout() != 0) timeout = annotation.timeout();
                        if(timeout == 0) timeout = 3000;
                        // 必须是接口类型的，并且没有被添加进入过的 直接通过代理 注册到Spring 容器里面
                        String fTypeName = field.getType().getName();
                        String beanName = group + '-' + version + '-' + fTypeName;
                        if (field.getType().isInterface() && interfaceName.add(beanName)) {
                            RpcRequest rpcRequest = new RpcRequest("","",null,null,group,version);
                            beanDefinition = new GenericBeanDefinition();

                            beanDefinition.getConstructorArgumentValues().addGenericArgumentValue(new NacosServiceAddress());
                            beanDefinition.getConstructorArgumentValues().addGenericArgumentValue(field.getType());
                            beanDefinition.getConstructorArgumentValues().addGenericArgumentValue(rpcRequest);
                            beanDefinition.getConstructorArgumentValues().addGenericArgumentValue(timeout);

                            beanDefinition.setBeanClassName(RpcFactoryBean.class.getName());

                            beanDefinition.setAttribute("beanVGName", beanName);

                            registry.registerBeanDefinition(beanName, beanDefinition);
                        }
                    }
                }
            }
        }
    }

    @Override
    public void setResourceLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    public synchronized static Channel startClient(String ip){
        if(channels.containsKey(ip)) return channels.get(ip);
        EventLoopGroup group = NettyAdapterFactory.getAdapter().createEventLoopGroup(8);
        // EventLoopGroup group = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());
        Bootstrap bootstrap = new Bootstrap();
        try{
            bootstrap.group(group)
                    .channel(NioSocketChannel.class)
                    .option(ChannelOption.SO_KEEPALIVE,true)
                    .handler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel socketChannel) throws Exception {
                            ChannelPipeline pl = socketChannel.pipeline();
                            pl.addLast(new RpcRequestEncoder());
                            pl.addLast(new RpcResponseDecoder());
                            pl.addLast(new RpcSendRequest());
                        }
                    });
            // TODO: 这里端口和 服务器地址要从注册中心获取
            // System.out.println("TODO: 这里端口和 服务器地址要从注册中心获取");
            String[] parts = ip.split(":");
            ChannelFuture future = bootstrap.connect(parts[0], Integer.parseInt(parts[1])).sync();
            channels.put(ip, future.channel());

        }catch (Exception e){
            throw new RuntimeException("NettyRpc Server is not running. Please start server firstly -> ");
        }
        return channels.get(ip);
    }

}