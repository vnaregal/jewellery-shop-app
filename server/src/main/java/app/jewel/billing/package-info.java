/**
 * Bills, payments and old gold of every kind of job (LLD 6.2, 7.4, 7.5, 8.7). Orders, repairs and sales use it, and it
 * depends on none of them.
 */
@ApplicationModule(allowedDependencies = {"shared", "signin", "setup", "customers", "rates", "jobs", "pricing", "audit"})
package app.jewel.billing;

import org.springframework.modulith.ApplicationModule;
