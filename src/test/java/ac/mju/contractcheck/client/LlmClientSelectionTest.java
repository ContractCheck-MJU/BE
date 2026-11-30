package ac.mju.contractcheck.client;

import static org.assertj.core.api.Assertions.assertThat;

import ac.mju.contractcheck.config.LlmConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** LLM 구현체를 설정(contractcheck.llm.provider)만으로 Claude와 Gemini 사이에서 바꿀 수 있는지 확인한다. */
class LlmClientSelectionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withUserConfiguration(LlmConfig.class, AnthropicLlmClient.class, GeminiLlmClient.class);

    @Test
    @DisplayName("provider를 지정하지 않거나 anthropic이면 AnthropicLlmClient가 등록된다")
    void defaultsToAnthropic() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(LlmClient.class);
            assertThat(context.getBean(LlmClient.class)).isInstanceOf(AnthropicLlmClient.class);
        });

        runner.withPropertyValues("contractcheck.llm.provider=anthropic").run(context -> {
            assertThat(context).hasSingleBean(LlmClient.class);
            assertThat(context.getBean(LlmClient.class)).isInstanceOf(AnthropicLlmClient.class);
        });
    }

    @Test
    @DisplayName("provider가 gemini이면 GeminiLlmClient가 등록되고 Anthropic 빈은 만들지 않는다")
    void selectsGeminiWhenConfigured() {
        runner.withPropertyValues("contractcheck.llm.provider=gemini").run(context -> {
            assertThat(context).hasSingleBean(LlmClient.class);
            assertThat(context.getBean(LlmClient.class)).isInstanceOf(GeminiLlmClient.class);
            assertThat(context).doesNotHaveBean(AnthropicLlmClient.class);
        });
    }
}
