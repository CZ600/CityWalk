package com.citywalk.server;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * CityWalk 启动入口。
 * 模块化单体(ADR-0001):7 个业务/平台模块共进程,边界由 ArchUnit 强制,
 * 拆分触发条件(单域 QPS > 2000 / 单表 > 2000 万)到了再沿模块边界切割。
 *
 * @EnableScheduling:券对账(5min)、Outbox 投递(W4)、布隆过滤器重建(W3)都挂在这里。
 */
@EnableScheduling
@ConfigurationPropertiesScan("com.citywalk")
@SpringBootApplication
@MapperScan("com.citywalk.**.mapper")
public class CitywalkApplication {

    public static void main(String[] args) {
        SpringApplication.run(CitywalkApplication.class, args);
    }
}
