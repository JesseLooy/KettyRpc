package org.nettyrpc.scan.client.utensil;

import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.naming.NamingFactory;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class NacosServiceAddress {

    private volatile NamingService namingService = null;
    // serviceName -> 缓存
    private static ConcurrentHashMap<String, CacheEntry> cache =
            new ConcurrentHashMap<>();

    // 默认缓存 30 秒，可以动态修改
    private static long expireSeconds = 30;

    // 用于负载均衡轮询
    private AtomicInteger rotate = new AtomicInteger(0);

    /**
     * 获取服务地址
     * 返回格式：10.0.0.1:8090
     */
    public String getAddress(String nacosAddr, String serviceName) {

        try {
            if(namingService == null){
                synchronized(this){
                    if(namingService == null){
                        namingService =
                                NamingFactory.createNamingService(nacosAddr);
                    }
                }
            }
        } catch (NacosException e) {
            throw new RuntimeException(e);
        }

        long now = System.currentTimeMillis();

        CacheEntry entry = cache.get(serviceName);

        // 没过期，直接返回
        if (entry != null && entry.expireTime > now) {
            return entry.address;
        }

        // 过期 / 不存在，重新查询 Nacos
        try {

            namingService.selectOneHealthyInstance(serviceName);
            List<Instance> instances =
                    namingService.selectInstances(
                            serviceName,
                            true
                    );
            int i = rotate.get();
            if(instances.isEmpty()){
                throw new RuntimeException(
                        "没有可用实例：" + serviceName
                );
            }
            Instance instance = instances.get(i % instances.size());
            rotate.set((i + 1) % instances.size());

            String address =
                    instance.getIp() + ":" + instance.getPort();

            CacheEntry newEntry = new CacheEntry();
            newEntry.address = address;
            newEntry.expireTime =
                    now + expireSeconds * 1000L;

            cache.put(serviceName, newEntry);

            return address;

        } catch (NacosException e) {
            throw new RuntimeException(
                    "获取服务地址失败：" + serviceName,
                    e
            );
        }
    }

    /**
     * 修改缓存时间，单位：秒
     */
    public void setExpireSeconds(long expireSeconds) {
        if (expireSeconds <= 0) {
            throw new IllegalArgumentException(
                    "expireSeconds 必须大于 0"
            );
        }

        this.expireSeconds = expireSeconds;
    }


    private static class CacheEntry {

        private String address;

        private long expireTime;
    }
}