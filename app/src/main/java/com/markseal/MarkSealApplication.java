package com.markseal;

import com.markseal.common.PasswordHashCommand;
import java.security.SecureRandom;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class MarkSealApplication {

    public static void main(String[] args) {
        if (args.length == 1 && PasswordHashCommand.NAME.equals(args[0])) {
            System.exit(PasswordHashCommand.run(System.console(), System.in, System.out, System.err));
        }
        SpringApplication.run(MarkSealApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    SecureRandom secureRandom() {
        return new SecureRandom();
    }
}
