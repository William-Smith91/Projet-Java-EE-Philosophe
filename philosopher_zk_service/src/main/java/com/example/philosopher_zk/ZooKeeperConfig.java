package com.example.philosopher_zk;

import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Client ZooKeeper (Curator) partagé par l'application. */
@Configuration
public class ZooKeeperConfig {

    @Bean(destroyMethod = "close")
    public CuratorFramework curator(@Value("${zookeeper.connect}") String connect,
                                    @Value("${zookeeper.session-timeout-ms}") int sessionTimeoutMs,
                                    @Value("${zookeeper.connection-timeout-ms}") int connectionTimeoutMs) {
        CuratorFramework client = CuratorFrameworkFactory.builder()
                .connectString(connect)
                .sessionTimeoutMs(sessionTimeoutMs)
                .connectionTimeoutMs(connectionTimeoutMs)
                .retryPolicy(new ExponentialBackoffRetry(500, 10))
                .build();
        client.start();
        return client;
    }
}
