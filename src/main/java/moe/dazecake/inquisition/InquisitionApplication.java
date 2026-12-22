package moe.dazecake.inquisition;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableAsync(proxyTargetClass = true)
@MapperScan("moe.dazecake.inquisition.mapper")
public class InquisitionApplication {

    public static void main(String[] args) {
        SpringApplication.run(InquisitionApplication.class, args);
    }

}
