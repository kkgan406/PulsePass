package com.pulsepass.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SeedConfigurationTest {
  private final DemoEventSeeder events = mock(DemoEventSeeder.class);

  @Test
  void missingPasswordFailsBeforeAnyAccountWrites() {
    var seeder = mock(DemoAccountSeeder.class);

    new ApplicationContextRunner()
        .withUserConfiguration(SeedConfiguration.class)
        .withBean(DemoAccountSeeder.class, () -> seeder)
        .withBean(DemoEventSeeder.class, () -> events)
        .withPropertyValues("spring.profiles.active=seed", "pulsepass.seed.password=")
        .run(
            context -> {
              assertThatThrownBy(
                      () ->
                          context
                              .getBean(ApplicationRunner.class)
                              .run(new DefaultApplicationArguments()))
                  .isInstanceOf(IllegalArgumentException.class)
                  .hasMessage(
                      "Seed password must have at least 12 characters and at most 72 UTF-8 bytes");
              verifyNoInteractions(seeder, events);
            });
  }

  @Test
  void ordinaryProfileDoesNotProvideInitializationRunner() {
    var seeder = mock(DemoAccountSeeder.class);

    new ApplicationContextRunner()
        .withUserConfiguration(SeedConfiguration.class)
        .withBean(DemoAccountSeeder.class, () -> seeder)
        .withBean(DemoEventSeeder.class, () -> events)
        .withPropertyValues("pulsepass.seed.password=synthetic-test-password")
        .run(
            context -> {
              assertThat(context).doesNotHaveBean(ApplicationRunner.class);
              verifyNoInteractions(seeder, events);
            });
  }

  @Test
  void seedProfileRequestsTwoHundredLoadUsersByDefault() {
    var seeder = mock(DemoAccountSeeder.class);

    new ApplicationContextRunner()
        .withUserConfiguration(SeedConfiguration.class)
        .withBean(DemoAccountSeeder.class, () -> seeder)
        .withBean(DemoEventSeeder.class, () -> events)
        .withPropertyValues(
            "spring.profiles.active=seed", "pulsepass.seed.password=synthetic-test-password")
        .run(
            context -> {
              context.getBean(ApplicationRunner.class).run(new DefaultApplicationArguments());

              var options = ArgumentCaptor.forClass(SeedOptions.class);
              verify(seeder).seed(options.capture());
              verify(events).seed();
              assertThat(options.getValue().loadUsers()).isEqualTo(200);
              assertThat(options.getValue().password()).isEqualTo("synthetic-test-password");
            });
  }
}
