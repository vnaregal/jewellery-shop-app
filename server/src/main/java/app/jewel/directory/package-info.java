/**
 * What needs customers, their jobs and their bills together (LLD 8.4). It owns no table.
 */
@ApplicationModule(allowedDependencies = {"shared", "signin", "customers", "jobs", "billing", "audit"})
package app.jewel.directory;

import org.springframework.modulith.ApplicationModule;
