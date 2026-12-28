/**
 * The gold rate the shop enters each day (LLD 8.4). A rate counts only on the day it was entered.
 */
@ApplicationModule(allowedDependencies = {"shared", "signin", "setup", "audit"})
package app.jewel.rates;

import org.springframework.modulith.ApplicationModule;
