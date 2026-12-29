/**
 * Custom orders, from the estimate to the finished ornament (LLD 7.1, 8.5).
 */
@ApplicationModule(allowedDependencies = {"shared", "signin", "setup", "customers", "rates", "platform", "billing",
        "pricing", "jobs", "audit"})
package app.jewel.orders;

import org.springframework.modulith.ApplicationModule;
