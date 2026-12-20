package com.onlyoffice;

import com.onlyoffice.config.OnlyOfficeProperties;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 独立文档服务启动入口。@author WangYunL */
@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(OnlyOfficeProperties.class)
public class OnlyOfficeApplication {
    public static void main(String[] args) {
        SpringApplication.run(OnlyOfficeApplication.class, args);
    }
}
