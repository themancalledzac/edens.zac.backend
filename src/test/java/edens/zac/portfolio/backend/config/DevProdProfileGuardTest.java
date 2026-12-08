package edens.zac.portfolio.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import edens.zac.portfolio.backend.Application;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;

/**
 * Boots a context found by scanning {@link Application}'s package the way the application does, so
 * the case fails if the guard stops registering, not only if its check changes.
 */
class DevProdProfileGuardTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(ScanForTheGuard.class);

  /** Excludes every bean but the guard so the cases run without a datasource. */
  @Configuration(proxyBeanMethods = false)
  @ComponentScan(
      basePackageClasses = Application.class,
      excludeFilters =
          @ComponentScan.Filter(
              type = FilterType.REGEX,
              pattern = "^(?!.*\\.DevProdProfileGuard$).*$"))
  static class ScanForTheGuard {}

  @ParameterizedTest
  @ValueSource(strings = {"prod,dev", "dev,prod"})
  void refusesToStartWithDevAndProdTogether(String profiles) {
    runner
        .withPropertyValues("spring.profiles.active=" + profiles)
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .rootCause()
                  .isInstanceOf(IllegalStateException.class)
                  .hasMessageContaining("dev")
                  .hasMessageContaining("prod");
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"prod", "dev", "default"})
  void startsUnderOneProfile(String profiles) {
    runner
        .withPropertyValues("spring.profiles.active=" + profiles)
        .run(context -> assertThat(context).hasNotFailed());
  }
}
