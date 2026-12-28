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

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.config.client.ConfigServerInstanceProvider;
import org.springframework.web.client.ResourceAccessException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for looking up the config server when some of the configured Eureka servers are
 * not available.
 *
 * @author Eren Direk
 */
class EurekaConfigServerFailoverTests {

	private static final String REGISTRY = """
			{"applications": {"versions__delta": "1", "apps__hashcode": "UP_1_", "application": [
				{"name": "CONFIGSERVER", "instance": [{
					"instanceId": "configserver-1", "app": "CONFIGSERVER", "hostName": "config.example.org",
					"ipAddr": "127.0.0.1", "vipAddress": "configserver", "status": "UP",
					"port": {"$": 8888, "@enabled": "true"},
					"dataCenterInfo": {
						"@class": "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo", "name": "MyOwn"}
				}]}
			]}}
			""";

	private final AtomicInteger availableServerCalls = new AtomicInteger();

	private HttpServer availableServer;

	private HttpServer failingServer;

	private String stoppedServerUrl;

	@BeforeEach
	void startServers() throws IOException {
		this.availableServer = startServer(200, REGISTRY, this.availableServerCalls);
		this.failingServer = startServer(503, "", new AtomicInteger());
		HttpServer stoppedServer = startServer(200, REGISTRY, new AtomicInteger());
		this.stoppedServerUrl = url(stoppedServer);
		stoppedServer.stop(0);
	}

	@AfterEach
	void stopServers() {
		this.availableServer.stop(0);
		this.failingServer.stop(0);
	}

	@Test
	void bootstrapperUsesNextServerWhenFirstIsDown() {
		assertConfigServerFound(getInstancesWithBootstrapper(this.stoppedServerUrl, url(this.availableServer)));
	}

	@Test
	void bootstrapperUsesNextServerWhenFirstRespondsWithError() {
		assertConfigServerFound(getInstancesWithBootstrapper(url(this.failingServer), url(this.availableServer)));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void bootstrapConfigurationUsesNextServerWhenFirstIsDown(boolean webClientEnabled) {
		contextRunner(webClientEnabled, this.stoppedServerUrl, url(this.availableServer))
			.run(context -> assertConfigServerFound(
					context.getBean(ConfigServerInstanceProvider.Function.class).apply("configserver")));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void nextServerNotCalledWhenFirstIsAvailable(boolean webClientEnabled) throws IOException {
		AtomicInteger nextServerCalls = new AtomicInteger();
		HttpServer nextServer = startServer(200, REGISTRY, nextServerCalls);
		try {
			contextRunner(webClientEnabled, url(this.availableServer), url(nextServer))
				.run(context -> assertConfigServerFound(
						context.getBean(ConfigServerInstanceProvider.Function.class).apply("configserver")));
		}
		finally {
			nextServer.stop(0);
		}
		assertThat(nextServerCalls).hasValue(0);
	}

	@Test
	void exceptionPropagatedWhenNoServerIsAvailable() {
		contextRunner(false, this.stoppedServerUrl, url(this.failingServer)).run(context -> {
			ConfigServerInstanceProvider.Function function = context
				.getBean(ConfigServerInstanceProvider.Function.class);
			assertThatThrownBy(() -> function.apply("configserver")).isInstanceOf(ResourceAccessException.class);
		});
	}

	private void assertConfigServerFound(List<ServiceInstance> instances) {
		assertThat(instances).extracting(ServiceInstance::getHost).containsExactly("config.example.org");
		assertThat(this.availableServerCalls).hasPositiveValue();
	}

	private List<ServiceInstance> getInstancesWithBootstrapper(String... urls) {
		AtomicReference<List<ServiceInstance>> instances = new AtomicReference<>();
		new SpringApplicationBuilder(TestConfig.class)
			.properties("spring.cloud.config.enabled=false", "spring.cloud.config.discovery.enabled=true",
					"spring.cloud.service-registry.auto-registration.enabled=false",
					"eureka.client.fetch-registry=false", "eureka.client.register-with-eureka=false",
					"eureka.client.service-url.defaultZone=" + String.join(",", urls))
			.addBootstrapRegistryInitializer(
					registry -> registry.addCloseListener(event -> instances.set(event.getBootstrapContext()
						.get(ConfigServerInstanceProvider.Function.class)
						.apply("configserver"))))
			.run()
			.close();
		return instances.get();
	}

	private ApplicationContextRunner contextRunner(boolean webClientEnabled, String... urls) {
		return new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(EurekaConfigServerBootstrapConfiguration.class))
			.withPropertyValues("spring.cloud.config.discovery.enabled=true",
					"eureka.client.webclient.enabled=" + webClientEnabled,
					"eureka.client.service-url.defaultZone=" + String.join(",", urls));
	}

	private static HttpServer startServer(int status, String body, AtomicInteger calls) throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext("/eureka/apps/", exchange -> {
			calls.incrementAndGet();
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, bytes.length > 0 ? bytes.length : -1);
			if (bytes.length > 0) {
				exchange.getResponseBody().write(bytes);
			}
			exchange.close();
		});
		server.start();
		return server;
	}

	private static String url(HttpServer server) {
		return "http://localhost:" + server.getAddress().getPort() + "/eureka/";
	}

	@SpringBootConfiguration
	@EnableAutoConfiguration
	static class TestConfig {

	}

}
