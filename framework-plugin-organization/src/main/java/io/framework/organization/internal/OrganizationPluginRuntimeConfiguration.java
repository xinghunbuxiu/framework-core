package io.framework.organization.internal;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** Private runtime of this plugin, loaded and closed together with its JAR. */
@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackageClasses = OrganizationDirectoryService.class)
public class OrganizationPluginRuntimeConfiguration {}
