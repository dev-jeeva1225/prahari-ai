package ai.prahari;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import ai.prahari.common.PrahariProperties;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(PrahariProperties.class)
public class PrahariGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(PrahariGatewayApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
