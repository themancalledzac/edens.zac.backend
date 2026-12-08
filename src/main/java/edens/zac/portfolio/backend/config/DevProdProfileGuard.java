package edens.zac.portfolio.backend.config;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when {@code dev} and {@code prod} are active together. Under both, the dev-only
 * disk-import routes are mapped and {@link DevLocalAdminFilter} treats loopback callers as admin,
 * which must never happen on the production box.
 */
@Component
@Profile("dev & prod")
class DevProdProfileGuard {

  DevProdProfileGuard() {
    throw new IllegalStateException(
        "The dev and prod profiles must not be active together: dev maps the disk-import routes"
            + " and makes loopback callers admin. Set SPRING_PROFILES_ACTIVE to exactly one.");
  }
}
