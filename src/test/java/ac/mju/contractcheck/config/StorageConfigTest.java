package ac.mju.contractcheck.config;

import static org.assertj.core.api.Assertions.assertThat;

import ac.mju.contractcheck.client.S3StorageClient;
import ac.mju.contractcheck.client.StorageClient;
import ac.mju.contractcheck.repository.PiiRuleRepository;
import ac.mju.contractcheck.service.PiiMaskingService;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.DefaultResourceLoader;

/** 앱이 저장소를 부르는 내부 주소와 브라우저에 주는 공개 주소를 나눌 수 있는지 확인한다. 외부 저장소는 부르지 않는다. */
class StorageConfigTest {

    private static final String INTERNAL = "http://seaweedfs:8333";
    private static final String PUBLIC = "https://files.contractcheck.test";
    private static final String KEY = "contracts/1/file";

    private static ApplicationContextRunner runner(String endpoint) {
        return new ApplicationContextRunner()
                .withBean(PiiMaskingService.class, () -> new PiiMaskingService(
                        new PiiRuleRepository(new DefaultResourceLoader(), "classpath:masking/pii-rules.yml")))
                .withUserConfiguration(StorageConfig.class)
                .withBean(S3StorageClient.class)
                .withPropertyValues(
                        "contractcheck.storage.endpoint=" + endpoint,
                        "contractcheck.storage.region=us-east-1",
                        "contractcheck.storage.bucket=contractcheck",
                        "contractcheck.storage.access-key=access",
                        "contractcheck.storage.secret-key=secret",
                        "contractcheck.storage.server-side-encryption=false");
    }

    private static URI presign(StorageClient storage) {
        return URI.create(storage.presignGet(KEY, Duration.ofMinutes(5)));
    }

    @Test
    @DisplayName("TC-UPL-017 공개 주소가 있으면 사전서명 URL은 공개 주소로 서명해 발급한다")
    void presignedUrlUsesPublicEndpoint() {
        runner(INTERNAL).withPropertyValues("contractcheck.storage.public-endpoint=" + PUBLIC).run(context -> {
            URI url = presign(context.getBean(StorageClient.class));

            assertThat(url.toString()).startsWith(PUBLIC + "/contractcheck/" + KEY + "?");
            assertThat(url.getQuery()).contains("X-Amz-SignedHeaders=host", "X-Amz-Expires=300", "X-Amz-Signature=");
        });
    }

    @Test
    @DisplayName("TC-UPL-017 공개 주소 설정이 없으면 사전서명 URL은 저장소 주소를 쓴다")
    void presignedUrlFallsBackToEndpointWhenUnset() {
        runner(INTERNAL).run(context -> assertThat(presign(context.getBean(StorageClient.class)).toString())
                .startsWith(INTERNAL + "/contractcheck/" + KEY + "?"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("TC-UPL-017 공개 주소가 비어 있으면 사전서명 URL은 저장소 주소를 쓴다")
    void presignedUrlFallsBackToEndpointWhenBlank(String blank) {
        runner(INTERNAL).withPropertyValues("contractcheck.storage.public-endpoint=" + blank)
                .run(context -> assertThat(presign(context.getBean(StorageClient.class)).toString())
                        .startsWith(INTERNAL + "/contractcheck/" + KEY + "?"));
    }

    @Test
    @DisplayName("공개 주소가 있어도 업로드·읽기·삭제는 내부 저장소 주소로 보낸다")
    void objectCallsStayOnInternalEndpoint() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        HttpServer internal = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        internal.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("DELETE") ? 204 : 200, -1);
            exchange.close();
        });
        internal.start();
        try {
            runner("http://127.0.0.1:" + internal.getAddress().getPort())
                    .withPropertyValues("contractcheck.storage.public-endpoint=" + PUBLIC)
                    .run(context -> {
                        StorageClient storage = context.getBean(StorageClient.class);
                        storage.put(KEY, new byte[] {1}, "application/pdf");
                        storage.get(KEY);
                        storage.delete(KEY);

                        assertThat(received).containsExactly("PUT /contractcheck/" + KEY,
                                "GET /contractcheck/" + KEY, "DELETE /contractcheck/" + KEY);
                    });
        } finally {
            internal.stop(0);
        }
    }
}
