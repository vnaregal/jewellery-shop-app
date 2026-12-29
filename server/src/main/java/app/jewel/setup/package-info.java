/**
 * What an owner decides about the shop: settings, carats, ornament types, GST rates and users (LLD 8.4).
 */
@ApplicationModule(allowedDependencies = {"shared", "signin", "audit", "pricing"})
package app.jewel.setup;

import org.springframework.modulith.ApplicationModule;
