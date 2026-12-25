const tool = (name, description, props = {}) => ({
  name,
  description,
  input_schema: {
    type: "object",
    properties: props,
    required: Object.keys(props)
  }
});

const s = { type: "string" };

const pick = (...v) => ({
  type: "string",
  enum: v
});

const tools = [
  tool("set_timer", "Поставить таймер", {
    seconds: { type: "integer" }
  }),

  tool("show_timers", "Выключить или посмотреть таймер"),

  tool("reminder", "Напоминание; time в формате 2027-01-15T09:00:00", {
    title: s,
    time: s
  }),

  tool("open_app", "Открыть приложение по названию на экране (например YouTube)", {
    name: s
  }),

  tool("youtube_search", "Найти видео", {
    query: s
  }),

  tool("music", "Управление музыкой", {
    action: pick("open", "play", "pause", "next", "previous")
  }),

  tool("volume", "Громкость", {
    direction: pick("up", "down")
  }),

  tool("settings", "Настройки телефона", {
    section: pick("wifi", "bluetooth", "main")
  }),
];

export default {
  async fetch(req, env) {
    if (
      req.method !== "POST" ||
      !env.APP_TOKEN ||
      req.headers.get("x-app-token") !== env.APP_TOKEN
    ) {
      return new Response("forbidden", { status: 403 });
    }

    const { messages, now } = await req.json();

    const r = await fetch("https://api.anthropic.com/v1/messages", {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-api-key": env.ANTHROPIC_API_KEY,
        "anthropic-version": "2023-06-01"
      },
      body: JSON.stringify({
        model: "claude-haiku-5-5",
        max_tokens: 600,
        tools,
        messages,
        system: `Ты JARVIS, спокойный, умный голосовой помощник с мягким юмором.
Отвечай кратко, без разметки, на языке пользователя (русский, казахский, английский).
Для действий вызывай инструменты.
Если команда непонятна, переспроси.
Сейчас ${now}.`
      }),
    });

    return new Response(r.body, {
      status: r.status,
      headers: { "content-type": "application/json" }
    });
  },
};