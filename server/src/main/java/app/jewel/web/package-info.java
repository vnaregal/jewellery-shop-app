/**
 * What every request passes through: request number, access rules and error answers.
 */
@ApplicationModule(allowedDependencies = {"shared", "signin"})
package app.jewel.web;

import org.springframework.modulith.ApplicationModule;
