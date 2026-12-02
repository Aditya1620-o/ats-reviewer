package com.atsreviewer.backend.storage;

import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import io.imagekit.client.ImageKitClient;
import io.imagekit.client.okhttp.ImageKitOkHttpClient;

@Configuration
public class ImageKitStorageConfiguration {
	@Bean
	ImageKitClient imageKitClient(
			@Value("${app.storage.imagekit.private-key:}") String privateKey,
			@Value("${app.storage.imagekit.url-endpoint:https://ik.imagekit.io/placeholder}") String urlEndpoint) {
		String key = (privateKey == null || privateKey.isBlank()) ? "dev_dummy_private_key" : privateKey;
		return ImageKitOkHttpClient.builder()
				.privateKey(key)
				.build();
	}

	@Bean
	RestClient imageKitApiRestClient(@Value("${app.storage.imagekit.private-key:}") String privateKey) {
		String key = (privateKey == null || privateKey.isBlank()) ? "dev_dummy_private_key" : privateKey;
		return RestClient.builder()
				.defaultHeaders(headers -> headers.setBasicAuth(key, ""))
				.build();
	}

	@Bean
	RestClient imageKitContentRestClient() {
		return RestClient.builder().build();
	}
}
