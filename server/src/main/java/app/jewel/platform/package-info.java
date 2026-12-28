/**
 * What the platform administrator does: plans, shops, renewal and blocking (LLD 8.3). Also says whether a shop may
 * start new work (LLD 7.6).
 */
@ApplicationModule(allowedDependencies = {"shared", "signin", "setup"})
package app.jewel.platform;

import org.springframework.modulith.ApplicationModule;
