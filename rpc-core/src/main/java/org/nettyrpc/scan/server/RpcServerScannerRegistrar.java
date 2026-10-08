package org.nettyrpc.scan.server;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.*;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import org.nettyrpc.annotation.server.EnableKettyRpcService;
import org.nettyrpc.annotation.server.KettyRpcService;
import org.nettyrpc.netty.server.RequestHandler;
import org.nettyrpc.netty.server.RpcRequestDecoder;
import org.nettyrpc.netty.server.RpcResponseEncoder;
import org.nettyrpc.netty.tools.IpTools;
import org.nettyrpc.scan.client.utensil.NettyAdapterFactory;
import org.nettyrpc.scan.server.utensil.RegistryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.ResourceLoaderAware;
import org.springframework.context.annotation.AnnotationBeanNameGenerator;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.beans.factory.config.BeanDefinition;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;


/**
 * Server 端里面的注册是 找目标类里面的所有接口的不同方法，注册成服务的
 * 把每一个不同的接口都要注册一个本类的实现，只是名字要按照接口自己的名字。
 * 因为调用服务时候是按照接口名字来进行的查找
 *
 *
 * 最新的可以改成根据类型查找，这样的话只有一个实现类是需要放到一个进入Ioc
 * 容器的。所以只需要放入一次就行了
 *
  */
public class RpcServerScannerRegistrar implements ImportBeanDefinitionRegistrar, ResourceLoaderAware,
                                                  ApplicationContextAware, EnvironmentAware{

    private static final Logger log = LoggerFactory.getLogger(RpcServerScannerRegistrar.class);
    private ResourceLoader resourceLoader;
    private ApplicationContext context;
    // serviceMap 是通过group -> version -> 具体类全限定类名+方法名。来唯一确定一个方法，并且加入到serviceMap中
    // sevice就是 把每一个对应的确定的方法，在所有实例都完成创建之后的回调里面 放入对应执行的Object
    public static final Set<String> serviceMap = new HashSet<>();
    public static final Map<String, Object> service = new ConcurrentHashMap<>();
    private static final AnnotationBeanNameGenerator GENERATOR =
            new AnnotationBeanNameGenerator();

    private int port;
    private String nacosAddr;
    @Override
    public void registerBeanDefinitions(AnnotationMetadata importingClassMetadata,
                                        BeanDefinitionRegistry registry) {

        // 率先注册了 单例都完成之后的回调
        BeanDefinitionBuilder builder =
                BeanDefinitionBuilder.genericBeanDefinition(RegistryService.class);

        registry.registerBeanDefinition("rpcServerInit", builder.getBeanDefinition());


        Map<String, Object> attributes =
                importingClassMetadata.getAnnotationAttributes(EnableKettyRpcService.class.getName());

        String[] basePackages = null;
        if (attributes != null) {
            basePackages = (String[]) attributes.get("basePackages");
        }

        if (basePackages == null || basePackages.length == 0) {
            String className = importingClassMetadata.getClassName();
            String basePackage = className.substring(0, className.lastIndexOf("."));
            basePackages = new String[]{basePackage};
        }

        scanClassAnnotation(basePackages, registry);

    }

    private void scanClassAnnotation(String[] basePackages, BeanDefinitionRegistry registry) {
        // 1. 创建 Spring 提供的类路径扫描器.false 表示不走默认规则
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        // 2. 告诉扫描器：只关心 @RpcService
        scanner.addIncludeFilter(new AnnotationTypeFilter(KettyRpcService.class));

        // 启动nettyRpc
        startServer();

        if (resourceLoader != null) {
            scanner.setResourceLoader(resourceLoader);
        }

        NamingService namingService = null;
        try {
            log.info("nacos注册地址:{}", nacosAddr);
            namingService = NamingFactory.createNamingService(nacosAddr);

        } catch (NacosException e) {
            log.error("nacos 注册失败:{}", e.getMessage());
            throw new RuntimeException(e);
        }



        // 3. 扫描指定包
        for (String basePackage : basePackages) {
            Set<BeanDefinition> beanDefinitions = scanner.findCandidateComponents(basePackage);

            for (BeanDefinition beanDefinition : beanDefinitions) {
                String name = beanDefinition.getBeanClassName();
                String group = null, version = null;
                Class<?>[] interfaces = null;
                try {
                    Class<?> aClass = Class.forName(name);
                    KettyRpcService annotation = aClass.getAnnotation(KettyRpcService.class);
                    // 获取group和version
                    group = annotation.group();
                    version = annotation.version();
                    interfaces = aClass.getInterfaces();
                } catch (ClassNotFoundException e) {
                    throw new RuntimeException(e);
                }
                String originBeanName = GENERATOR.generateBeanName(beanDefinition, registry);
                registry.registerBeanDefinition(originBeanName, beanDefinition);

                // 扫描所有的接口，注册接口里面的方法
                for (Class<?> anInterface : interfaces) {
                    Method[] methods = anInterface.getDeclaredMethods();

                    boolean add = serviceMap.add(group+"-"+version+'-'+ anInterface.getName());
                    if(add){
                        registry.registerAlias(originBeanName, group+"-"+version+'-'+ anInterface.getName());
                        // 注册进 注册中心，
                    }
                    try {
                        namingService.registerInstance(
                                group+"-"+version+'-'+ anInterface.getName(),
                                IpTools.getWlanIp(),
                                port
                        );
                    } catch (Exception e) {
                        System.out.println("注册到Nacos失败");
                        System.out.println("注册到Nacos失败");
                        throw new RuntimeException(e);
                    }
                }
            }
        }
    }

    @Override
    public void setResourceLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }


    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.context = applicationContext;
    }

    private final AtomicBoolean startNettyServer = new AtomicBoolean(false);
    public synchronized void startServer(){
        if(startNettyServer.compareAndSet(false, true)){
            new Thread(()->{
                try{
//                    EventLoopGroup bossGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
//                    EventLoopGroup workerGroup = new MultiThreadIoEventLoopGroup(NioIoHandler.newFactory());
                    EventLoopGroup bossGroup = NettyAdapterFactory.getAdapter().createEventLoopGroup(1);
                    EventLoopGroup workerGroup = NettyAdapterFactory.getAdapter().createEventLoopGroup(8);

                    ServerBootstrap bootstrap = new ServerBootstrap();

                    bootstrap.group(bossGroup,workerGroup)
                            .channel(NioServerSocketChannel.class)
                            .childOption(ChannelOption.SO_KEEPALIVE,true)
                            .childHandler(new ChannelInitializer<SocketChannel>() {
                                @Override
                                protected void initChannel(SocketChannel socketChannel) throws Exception {
                                    ChannelPipeline pl = socketChannel.pipeline();
                                    pl.addLast(new RpcResponseEncoder());
                                    pl.addLast(new RpcRequestDecoder());
                                    pl.addLast(new RequestHandler());
                                }
                            });
                    bootstrap.bind(port).sync();
                }catch (Exception e){
                    startNettyServer.set(false);
                    throw new RuntimeException("Unknown Exception -> " + e);
                }

            }).start();
        }

    }

    @Override
    public void setEnvironment(Environment env) {
        this.port = env.getProperty(
                "kettyrpc.port",
                Integer.class,
                8080
        );
        this.nacosAddr = env.getProperty(
                "nacos.addr",
                String.class,
                "127.0.0.1:8848"
        );

    }
}



//                  for (Method method : methods) {
//                      name = anInterface.getName();
//                      Class<?>[] parameterTypes = method.getParameterTypes();
//                      name = name + "#" + method.getName() + "(";
//                      for (int i = 0; i < parameterTypes.length; i++) {
//                          name +=  parameterTypes[i].getName();
//                          if(i != parameterTypes.length - 1) {
//                              name += ",";
//                          }
//                      }
//                      name += ");