package ac.mju.contractcheck.config;

import ac.mju.contractcheck.global.interceptor.AnthropicCallLoggingInterceptor;
import ac.mju.contractcheck.global.interceptor.ExternalCallLog;
import ac.mju.contractcheck.global.interceptor.RestCallLoggingInterceptor;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import java.net.http.HttpClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 설명 생성 LLM 클라이언트 설정({@code contractcheck.llm.provider=anthropic|gemini}).
 * 만들 때 접속하지 않으므로 키가 없어도(unset) 앱은 뜨고 설명 생성만 실패한다.
 */
@Configuration
@EnableConfigurationProperties({LlmProperties.class, GeminiProperties.class})
@Import(ExternalCallLogConfig.class)
public class LlmConfig {

    @Bean
    @ConditionalOnProperty(prefix = "contractcheck.llm", name = "provider", havingValue = "anthropic", matchIfMissing = true)
    public AnthropicClient anthropicClient(LlmProperties properties, ExternalCallLog log) {
        return AnthropicOkHttpClient.builder()
                .apiKey(properties.apiKey())
                .timeout(properties.timeout())
                .maxRetries(properties.maxRetries())
                .addInterceptor(new AnthropicCallLoggingInterceptor(log))
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "contractcheck.llm", name = "provider", havingValue = "gemini")
    public RestClient geminiRestClient(LlmProperties llm, GeminiProperties gemini, ExternalCallLog log) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(llm.timeout()).build());
        factory.setReadTimeout(llm.timeout());
        return RestClient.builder()
                .baseUrl(gemini.baseUrl())
                .requestFactory(factory)
                .requestInterceptor(new RestCallLoggingInterceptor("gemini", log, true))
                .build();
    }
}
