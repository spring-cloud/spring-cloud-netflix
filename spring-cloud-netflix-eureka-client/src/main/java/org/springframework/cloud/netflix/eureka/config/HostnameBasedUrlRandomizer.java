/*
 * Copyright 2013-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.cloud.netflix.eureka.config;

import java.util.List;

import com.netflix.discovery.EurekaClientConfig;
import com.netflix.discovery.endpoint.EndpointUtils;
import com.netflix.discovery.shared.resolver.DefaultEndpoint;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.config.client.ConfigServerConfigDataLocationResolver.PropertyResolver;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

public final class HostnameBasedUrlRandomizer implements EndpointUtils.ServiceUrlRandomizer {

	private static final String EUREKA_INSTANCE_HOSTNAME = "eureka.instance.hostname";

	private final String hostname;

	HostnameBasedUrlRandomizer(String hostname) {
		this.hostname = hostname;
	}

	@Override
	public void randomize(List<String> urlList) {
		int listSize = 0;
		if (urlList != null) {
			listSize = urlList.size();
		}
		if (!StringUtils.hasText(hostname) || listSize == 0) {
			return;
		}
		// Find the hashcode of the instance hostname and use it to find an entry
		// and then arrange the rest of the entries after this entry.
		int instanceHashcode = hostname.hashCode();
		if (instanceHashcode < 0) {
			instanceHashcode = instanceHashcode * -1;
		}
		int backupInstance = instanceHashcode % listSize;
		for (int i = 0; i < backupInstance; i++) {
			String zone = urlList.remove(0);
			urlList.add(zone);
		}
	}

	public static String getEurekaUrl(EurekaClientConfig config, String hostname) {
		return getEurekaUrls(config, hostname).get(0);
	}

	private static List<String> getEurekaUrls(EurekaClientConfig config, String hostname) {
		return EndpointUtils.getDiscoveryServiceUrls(config, EurekaClientConfigBean.DEFAULT_ZONE,
				new HostnameBasedUrlRandomizer(hostname));
	}

	static List<DefaultEndpoint> endpoints(EurekaClientConfig config, Environment env) {
		return endpoints(config, env.getProperty(EUREKA_INSTANCE_HOSTNAME));
	}

	static List<DefaultEndpoint> endpoints(EurekaClientConfig config, PropertyResolver propertyResolver) {
		return endpoints(config, propertyResolver.get(EUREKA_INSTANCE_HOSTNAME, String.class, null));
	}

	private static List<DefaultEndpoint> endpoints(EurekaClientConfig config, String hostname) {
		return getEurekaUrls(config, hostname).stream().map(DefaultEndpoint::new).toList();
	}

	public static DefaultEndpoint randomEndpoint(EurekaClientConfig config, Environment env) {
		String hostname = env.getProperty(EUREKA_INSTANCE_HOSTNAME);
		return new DefaultEndpoint(getEurekaUrl(config, hostname));
	}

	public static DefaultEndpoint randomEndpoint(EurekaClientConfig config, Binder binder) {
		String hostname = binder.bind(EUREKA_INSTANCE_HOSTNAME, String.class).orElseGet(() -> null);
		return new DefaultEndpoint(getEurekaUrl(config, hostname));
	}

	public static DefaultEndpoint randomEndpoint(EurekaClientConfig config, PropertyResolver propertyResolver) {
		String hostname = propertyResolver.get(EUREKA_INSTANCE_HOSTNAME, String.class, null);
		return new DefaultEndpoint(getEurekaUrl(config, hostname));
	}

}
