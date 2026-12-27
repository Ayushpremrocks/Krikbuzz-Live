package com.krikbuzz.common;

import java.io.IOException;
import java.time.Duration;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * Serves the React build when it is packaged into the jar under {@code static/} (single-service
 * hosting such as Render). With Caddy in front, the jar has no {@code static/} folder and this is
 * inert. Hashed assets are cached forever; everything else revalidates. Unknown client-side
 * routes fall back to {@code index.html}, but API, actuator, WebSocket and file-like paths never
 * do, so they keep their JSON 404s.
 */
@Configuration
class SpaWebConfig implements WebMvcConfigurer {

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/assets/**")
			.addResourceLocations("classpath:/static/assets/")
			.setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
		registry.addResourceHandler("/**")
			.addResourceLocations("classpath:/static/")
			.setCacheControl(CacheControl.noCache())
			.resourceChain(true)
			.addResolver(new SpaFallbackResolver());
	}

	static final class SpaFallbackResolver extends PathResourceResolver {

		@Override
		protected Resource getResource(String resourcePath, Resource location) throws IOException {
			Resource found = super.getResource(resourcePath, location);
			if (found != null || !isClientRoute(resourcePath)) {
				return found;
			}
			Resource index = location.createRelative("index.html");
			return index.isReadable() ? index : null;
		}

		static boolean isClientRoute(String path) {
			String first = path.contains("/") ? path.substring(0, path.indexOf('/')) : path;
			boolean reserved = first.equals("api") || first.equals("actuator") || first.equals("ws")
					|| first.equals("assets");
			String last = path.substring(path.lastIndexOf('/') + 1);
			return !reserved && !last.contains(".");
		}

	}

}
