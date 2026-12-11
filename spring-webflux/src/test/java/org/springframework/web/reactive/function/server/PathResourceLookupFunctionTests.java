/*
 * Copyright 2002-2018 the original author or authors.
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

package org.springframework.web.reactive.function.server;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Function;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * @author Arjen Poutsma
 */
public class PathResourceLookupFunctionTests {

	@Rule
	public final TemporaryFolder temporaryFolder = new TemporaryFolder();


	@Test
	public void normal() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction
				function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/response.txt"))
				.build();
		Mono<Resource> result = function.apply(request);

		File expected = new ClassPathResource("response.txt", getClass()).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void subPath() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/child/response.txt"))
				.build();
		Mono<Resource> result = function.apply(request);
		String path = "org/springframework/web/reactive/function/server/child/response.txt";
		File expected = new ClassPathResource(path).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void notFound() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/foo"))
				.build();
		Mono<Resource> result = function.apply(request);
		StepVerifier.create(result)
				.expectComplete()
				.verify();
	}

	@Test
	public void encodedPathTraversal() throws Exception {
		// Use a location that must never be consulted: i.e. we're only testing upfront validations...
		Resource location = mock(Resource.class);
		given(location.createRelative(any())).willThrow(new AssertionError("Resource should not be resolved"));

		// Singly encoded
		testEncodedPathTraversal(location, "/resources/%2E%2E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%2E%2E%2Ftestsecret/secret.txt");

		// Doubly encoded
		testEncodedPathTraversal(location, "/resources/%252E%252E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%252E%252E%252Ftestsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%252F%252F%252E%252E%252F%252F%252E%252E/testsecret/secret.txt");

		// "//" or a symbolic link ahead of "..": StringUtils#cleanPath cancels the ".."
		// against the preceding path segment, while the file system does not
		testEncodedPathTraversal(location, "/resources/%2F%2F..%2Ftestsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%2F%2F%2E%2E%2Ftestsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/%5C%5C..%5Ctestsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/link/%2E%2E/testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/link/../testsecret/secret.txt");
		testEncodedPathTraversal(location, "/resources/link/%252E%252E/testsecret/secret.txt");
	}

	@Test // CVE-2026-41843
	public void protectedDirectoriesAreCaseInsensitive() throws Exception {
		// Use a location that must never be consulted: i.e. we're only testing upfront validations...
		Resource location = mock(Resource.class);
		given(location.createRelative(any())).willThrow(new AssertionError("Resource should not be resolved"));

		testEncodedPathTraversal(location, "/resources/WEB-INF/web.xml");
		testEncodedPathTraversal(location, "/resources/web-inf/web.xml");
		testEncodedPathTraversal(location, "/resources/Web-Inf/web.xml");
		testEncodedPathTraversal(location, "/resources/META-INF/MANIFEST.MF");
		testEncodedPathTraversal(location, "/resources/meta-inf/manifest.mf");
		testEncodedPathTraversal(location, "/resources/Meta-Inf/MANIFEST.MF");
		testEncodedPathTraversal(location, "/resources/%77eb-inf/web.xml");
	}

	@Test // CVE-2026-41843
	public void protectedDirectoriesAreCaseInsensitiveOnFileSystem() throws Exception {
		File publicFolder = initFileSystemLocation();
		File webInf = new File(publicFolder, "web-inf");
		Assume.assumeTrue(webInf.mkdir());
		Files.write(new File(webInf, "web.xml").toPath(), "secret".getBytes(StandardCharsets.UTF_8));
		File metaInf = new File(publicFolder, "meta-inf");
		Assume.assumeTrue(metaInf.mkdir());
		Files.write(new File(metaInf, "MANIFEST.MF").toPath(), "secret".getBytes(StandardCharsets.UTF_8));
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(publicFolder.getPath() + "/"));

		// A resource under the location is still served
		testResourceServed(function, "/resources/response.txt");

		// Lower and mixed case variants of the protected directories are rejected
		testPathTraversal(function, "/resources/web-inf/web.xml");
		testPathTraversal(function, "/resources/meta-inf/MANIFEST.MF");
		testPathTraversal(function, "/resources/%77eb-inf/web.xml");
		testPathTraversal(function, "/resources/%6Deta-inf/MANIFEST.MF");
	}

	private void testEncodedPathTraversal(Resource location, String requestPath) {
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);

		StepVerifier.create(function.apply(request(requestPath)))
				.expectComplete()
				.verify();
	}

	@Test
	public void pathTraversalWithDuplicateSlashes() throws Exception {
		File publicFolder = initFileSystemLocation();
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(publicFolder.getPath() + "/"));

		// A resource under the location is still served
		testResourceServed(function, "/resources/response.txt");

		// "public//../secret.txt" resolves to the secret file one level above the location
		testPathTraversal(function, "/resources/%2F%2F..%2Fsecret.txt");
		testPathTraversal(function, "/resources/%2F%2F%2E%2E%2Fsecret.txt");
		testPathTraversal(function, "/resources/%2F%2F..%2F%2F..%2F" + publicFolder.getParentFile().getName() + "%2Fsecret.txt");
	}

	@Test
	public void pathTraversalWithSymbolicLink() throws Exception {
		File publicFolder = initFileSystemLocation();
		File otherFolder = this.temporaryFolder.newFolder("other");
		Files.write(new File(otherFolder, "other.txt").toPath(), "other".getBytes(StandardCharsets.UTF_8));
		try {
			Files.createSymbolicLink(new File(publicFolder, "link").toPath(), otherFolder.toPath());
		}
		catch (IOException | UnsupportedOperationException ex) {
			Assume.assumeNoException(ex);
		}
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(publicFolder.getPath() + "/"));

		// Resources under the location, also through the symbolic link, are still served
		testResourceServed(function, "/resources/response.txt");
		testResourceServed(function, "/resources/link/other.txt");

		// "public/link/../secret.txt" resolves to "other/../secret.txt" on the file system,
		// i.e. the secret file one level above the location
		testPathTraversal(function, "/resources/link/%2E%2E/secret.txt");
		testPathTraversal(function, "/resources/link/%2e%2e/secret.txt");
		testPathTraversal(function, "/resources/link/../secret.txt");
		testPathTraversal(function, "/resources/link%2F..%2Fsecret.txt");
	}

	private File initFileSystemLocation() throws IOException {
		File root = this.temporaryFolder.getRoot();
		Files.write(new File(root, "secret.txt").toPath(), "secret".getBytes(StandardCharsets.UTF_8));
		File publicFolder = this.temporaryFolder.newFolder("public");
		Files.write(new File(publicFolder, "response.txt").toPath(), "public".getBytes(StandardCharsets.UTF_8));
		return publicFolder;
	}

	private void testResourceServed(PathResourceLookupFunction function, String requestPath) {
		StepVerifier.create(function.apply(request(requestPath)))
				.expectNextMatches(Resource::isReadable)
				.expectComplete()
				.verify();
	}

	private void testPathTraversal(PathResourceLookupFunction function, String requestPath) {
		StepVerifier.create(function.apply(request(requestPath)))
				.expectComplete()
				.verify();
	}

	private ServerRequest request(String requestPath) {
		// Use the URI variant to keep the raw, encoded request path as-is
		return MockServerRequest.builder()
				.uri(URI.create("https://localhost" + requestPath))
				.build();
	}

	@Test
	public void composeResourceLookupFunction() throws Exception {
		ClassPathResource defaultResource = new ClassPathResource("response.txt", getClass());

		Function<ServerRequest, Mono<Resource>> lookupFunction =
				new PathResourceLookupFunction("/resources/**",
						new ClassPathResource("org/springframework/web/reactive/function/server/"));

		Function<ServerRequest, Mono<Resource>> customLookupFunction =
				lookupFunction.andThen(resourceMono -> resourceMono
								.switchIfEmpty(Mono.just(defaultResource)));

		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/foo"))
				.build();

		Mono<Resource> result = customLookupFunction.apply(request);
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return defaultResource.getFile().equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

}
