package org.nettyrpc.netty.client;

import org.nettyrpc.annotation.client.KettyRpcClass;
import org.nettyrpc.annotation.client.KettyRpcRef;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.InstantiationAwareBeanPostProcessor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Field;

public class KettyRpcBeanPostProcessor
        implements InstantiationAwareBeanPostProcessor, BeanFactoryAware {

    private DefaultListableBeanFactory beanFactory;
    @Override
    public boolean postProcessAfterInstantiation(
            Object bean,
            String beanName) {

        Class<?> clazz = ClassUtils.getUserClass(bean);
        if (!clazz.isAnnotationPresent(KettyRpcClass.class)) {
            return true;
        }
        Field[] fields = clazz.getDeclaredFields();

        KettyRpcClass rpcClass = clazz.getAnnotation(KettyRpcClass.class);
        if (rpcClass == null) {
            return true;
        }
        // 类级别默认配置
        String group = rpcClass.group();
        String version = rpcClass.version();

        // 关键：继续让 Spring 做后续属性填充
        for (Field field : fields) {

            KettyRpcRef ref = field.getAnnotation(KettyRpcRef.class);
            // 没有 @KettyRpcRef 就跳过
            if (ref == null) {
                continue;
            }

            if (!ref.group().isBlank()) {
                group = ref.group();
            }
            if (!ref.version().isBlank()) {
                version = ref.version();
            }
            String name = group + '-' + version + '-' + field.getType().getName();


            field.setAccessible(true);

            try {
                field.set(bean, beanFactory.getBean(name));
            } catch (IllegalAccessException e) {
                throw new RuntimeException(e);
            }

        }
        return true;
    }


    @Override
    public void setBeanFactory(BeanFactory beanFactory) {
        this.beanFactory = (DefaultListableBeanFactory) beanFactory;
    }
}