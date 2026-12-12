package com.pulsepass.seed;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
public class SeedConfiguration {
  @Bean
  @Profile("seed")
  ApplicationRunner seedAccounts(
      DemoAccountSeeder seeder, DemoEventSeeder events, Environment environment) {
    return arguments -> {
      seeder.seed(
          new SeedOptions(
              environment.getProperty("pulsepass.seed.password"),
              environment.getProperty("pulsepass.seed.load-users", Integer.class, 200)));
      events.seed();
    };
  }
}
