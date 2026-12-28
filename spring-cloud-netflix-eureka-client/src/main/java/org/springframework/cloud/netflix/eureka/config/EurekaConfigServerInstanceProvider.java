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

import java.util.ArrayList;
import java.util.List;

import com.netflix.appinfo.InstanceInfo;
import com.netflix.discovery.EurekaClientConfig;
import com.netflix.discovery.shared.Applications;
import com.netflix.discovery.shared.transport.EurekaHttpClient;
import com.netflix.discovery.shared.transport.EurekaHttpResponse;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.netflix.eureka.EurekaServiceInstance;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;

/**
 * @author Tang Xiong
 */
public class EurekaConfigServerInstanceProvider {

	private final Log log;

	private final List<EurekaHttpClient> clients;

	private final EurekaClientConfig config;

	public EurekaConfigServerInstanceProvider(EurekaHttpClient client, EurekaClientConfig config) {
		this(LogFactory.getLog(EurekaConfigServerInstanceProvider.class), client, config);
	}

	public EurekaConfigServerInstanceProvider(Log log, EurekaHttpClient client, EurekaClientConfig config) {
		this(log, List.of(client), config);
	}

	/**
	 * @param clients clients for the configured Eureka servers, in the order in which
	 * they should be tried
	 * @param config the Eureka client configuration
	 */
	EurekaConfigServerInstanceProvider(List<EurekaHttpClient> clients, EurekaClientConfig config) {
		this(LogFactory.getLog(EurekaConfigServerInstanceProvider.class), clients, config);
	}

	private EurekaConfigServerInstanceProvider(Log log, List<EurekaHttpClient> clients, EurekaClientConfig config) {
		this.log = log;
		this.clients = clients;
		this.config = config;
	}

	public List<ServiceInstance> getInstances(String serviceId) {
		if (log.isDebugEnabled()) {
			log.debug("eurekaConfigServerInstanceProvider finding instances for " + serviceId);
		}
		List<ServiceInstance> instances = new ArrayList<>();
		Applications applications = getApplications();
		if (applications == null) {
			return instances;
		}

		applications.shuffleInstances(config.shouldFilterOnlyUpInstances());
		List<InstanceInfo> infos = applications.getInstancesByVirtualHostName(serviceId);
		for (InstanceInfo info : infos) {
			instances.add(new EurekaServiceInstance(info));
		}
		if (log.isDebugEnabled()) {
			log.debug("eurekaConfigServerInstanceProvider found " + infos.size() + " instance(s) for " + serviceId
					+ ", " + instances);
		}
		return instances;
	}

	@Nullable
	private Applications getApplications() {
		RuntimeException failure = null;
		for (EurekaHttpClient client : clients) {
			try {
				EurekaHttpResponse<Applications> response = getApplications(client);
				if (isSuccessful(response) && response.getEntity() != null) {
					return response.getEntity();
				}
				log.warn("Fetching the registry from a Eureka server failed with status code "
						+ response.getStatusCode());
			}
			catch (RuntimeException ex) {
				log.warn("Fetching the registry from a Eureka server failed: " + ex.getMessage());
				failure = ex;
			}
		}
		if (failure != null) {
			throw failure;
		}
		return null;
	}

	private EurekaHttpResponse<Applications> getApplications(EurekaHttpClient client) {
		String remoteRegionsStr = config.fetchRegistryForRemoteRegions();
		String[] remoteRegions = remoteRegionsStr == null ? null : remoteRegionsStr.split(",");
		return config.getRegistryRefreshSingleVipAddress() == null ? client.getApplications(remoteRegions)
				: client.getVip(config.getRegistryRefreshSingleVipAddress(), remoteRegions);
	}

	private boolean isSuccessful(EurekaHttpResponse<Applications> response) {
		HttpStatus httpStatus = HttpStatus.resolve(response.getStatusCode());
		return httpStatus != null && httpStatus.is2xxSuccessful();
	}

}
