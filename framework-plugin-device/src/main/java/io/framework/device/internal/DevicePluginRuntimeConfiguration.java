package io.framework.device.internal;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/** Private runtime of this plugin, loaded and closed together with its JAR. */
@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackageClasses = DeviceRegistryService.class)
public class DevicePluginRuntimeConfiguration {}
