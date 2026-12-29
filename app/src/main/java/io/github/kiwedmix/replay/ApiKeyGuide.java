package io.github.kiwedmix.replay;

/** Official provider portals. Guidance is localized in ReplayLocale; never contains a credential. */
final class ApiKeyGuide {
    private ApiKeyGuide(){}
    record Entry(String provider,String steps,String url){}
    static Entry entry(String provider) {
        return switch(provider) {
            case Models.DEMO -> new Entry(provider,
                    "Демо работает на устройстве с подготовленными ответами. Ключ, регистрация и сеть не нужны.", "");
            case Models.CHATGPT -> new Entry(provider,
                    "Ключ не нужен. Выбери ChatGPT в настройках модели, продолжи вход через системный браузер и разреши использование плана. Затем загрузи доступные модели и выбери одну. Учитывается допустимое использование твоего плана или кредитов ChatGPT, а не отдельный API-биллинг.",
                    "https://developers.openai.com/siwc/token-sharing-open-source/sign-in");
            case Models.GROQ -> new Entry(provider,
                    "Войди в GroqCloud Console, выбери проект, открой API Keys и создай ключ. Проверь доступные модели и лимиты своего аккаунта.",
                    "https://console.groq.com/keys");
            case Models.ROUTER -> new Entry(provider,
                    "Войди в OpenRouter, открой Keys и создай ключ с понятным именем. При необходимости задай лимит расходов. Для бесплатного доступа выбирай openrouter/free или доступную модель с суффиксом :free.",
                    "https://openrouter.ai/keys");
            case Models.GEMINI -> new Entry(provider,
                    "Войди в Google AI Studio. Открой API Keys, выбери или создай проект и нажми Create API key. Убедись, что выбранная модель доступна в этом проекте; проверь квоты и настройки оплаты.",
                    "https://aistudio.google.com/apikey");
            case Models.NIM -> new Entry(provider,
                    "Войди в NVIDIA API Catalog, открой доступную серверную модель и нажми Get API Key. Доступ и пробные квоты зависят от аккаунта и модели.",
                    "https://build.nvidia.com/explore/discover");
            case Models.SILICON -> new Entry(provider,
                    "Войди в международную консоль SiliconFlow, открой API Keys и нажми Create API Key. Проверь доступность модели, баланс и тариф. Пробные кредиты не являются постоянным бесплатным доступом.",
                    "https://cloud.siliconflow.com/account/ak");
            case Models.DEEPSEEK -> new Entry(provider,
                    "Войди на платформу DeepSeek API, открой API Keys и создай ключ. Прямой API тарифицируется отдельно от сайта и приложения DeepSeek; проверь баланс и стоимость.",
                    "https://platform.deepseek.com/api_keys");
            case Models.KIMI -> new Entry(provider,
                    "Войди в Kimi API Platform, открой API Keys в консоли и создай ключ. Проверь доступные модели и биллинг API отдельно от чата Kimi.",
                    "https://platform.kimi.ai/console/projects/api-keys");
            case Models.QWEN -> new Entry(provider,
                    "Войди в Qwen Cloud и выбери регион Singapore. В API Keys создай ключ Pay-As-You-Go для этого региона; Token Plan использует другой адрес и не поддерживается Replay. Проверь модель, квоту и расходы.",
                    "https://docs.qwencloud.com/api-reference/preparation/api-key");
            default -> throw new IllegalArgumentException("Unknown provider");
        };
    }
}
