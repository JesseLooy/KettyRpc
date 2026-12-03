package org.nettyrpc.scan.server;

import org.nettyrpc.annotation.server.EnableKettyRpcService;
import org.nettyrpc.annotation.server.KettyRpcService;
import org.nettyrpc.scan.server.utensil.RegistryService;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.ManagedSet;
import org.springframework.context.ResourceLoaderAware;
import org.springframework.context.annotation.AnnotationBeanNameGenerator;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

import java.util.Map;
import java.util.Set;

public class RpcServerScannerRegistrar implements ImportBeanDefinitionRegistrar, ResourceLoaderAware {
    private static final String SERVER_BEAN_NAME = "rpcServerInit";
    private static final AnnotationBeanNameGenerator GENERATOR = new AnnotationBeanNameGenerator();

    private ResourceLoader resourceLoader;

    @Override
    public void registerBeanDefinitions(AnnotationMetadata metadata, BeanDefinitionRegistry registry) {
        Set<String> serviceNames = serviceNames(registry);
        Map<String, Object> attributes = metadata.getAnnotationAttributes(EnableKettyRpcService.class.getName());
        String[] basePackages = attributes == null ? null : (String[]) attributes.get("basePackages");
        if (basePackages == null || basePackages.length == 0) {
            basePackages = new String[]{ClassUtils.getPackageName(metadata.getClassName())};
        }

        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(KettyRpcService.class));
        if (resourceLoader != null) {
            scanner.setResourceLoader(resourceLoader);
        }
        ClassLoader classLoader = resourceLoader == null ? ClassUtils.getDefaultClassLoader()
                : resourceLoader.getClassLoader();

        for (String basePackage : basePackages) {
            for (BeanDefinition definition : scanner.findCandidateComponents(basePackage)) {
                Class<?> beanClass = ClassUtils.resolveClassName(definition.getBeanClassName(), classLoader);
                KettyRpcService annotation = beanClass.getAnnotation(KettyRpcService.class);
                String beanName = GENERATOR.generateBeanName(definition, registry);
                registry.registerBeanDefinition(beanName, definition);
                for (Class<?> serviceInterface : beanClass.getInterfaces()) {
                    String serviceName = annotation.group() + '-' + annotation.version() + '-' + serviceInterface.getName();
                    if (serviceNames.add(serviceName)) {
                        registry.registerAlias(beanName, serviceName);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Set<String> serviceNames(BeanDefinitionRegistry registry) {
        if (registry.containsBeanDefinition(SERVER_BEAN_NAME)) {
            return (Set<String>) registry.getBeanDefinition(SERVER_BEAN_NAME)
                    .getConstructorArgumentValues().getIndexedArgumentValues().get(0).getValue();
        }
        var names = new ManagedSet<String>();
        registry.registerBeanDefinition(SERVER_BEAN_NAME, BeanDefinitionBuilder.genericBeanDefinition(RegistryService.class)
                .addConstructorArgValue(names).getBeanDefinition());
        return names;
    }

    @Override
    public void setResourceLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }
}
