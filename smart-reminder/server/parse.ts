/**
 * Маленький сервер «Помню»: превращает фразу в структуру напоминания.
 *
 * Телефон сначала разбирает фразу сам (правила из demo/engine.js). Сюда он отправляет
 * только то, что правила не поняли: «как вернусь с прогулки и покормлю пса — собрать сумку в бассейн».
 * Координаты и история перемещений на сервер не попадают — только текст, текущее время и список
 * названий мест пользователя.
 *
 * Запуск:
 *   npm i @anthropic-ai/sdk zod
 *   ant auth login        # или задайте ANTHROPIC_API_KEY
 *   npx tsx parse.ts
 */
import { createServer } from "node:http";
import Anthropic from "@anthropic-ai/sdk";
import { zodOutputFormat } from "@anthropic-ai/sdk/helpers/zod";
import { z } from "zod";

const client = new Anthropic();

const Reminder = z.object({
  title: z.string().describe("Короткий заголовок дела, 2–6 слов"),
  items: z.array(z.string()).describe("Пункты списка, если их больше одного; иначе пустой массив"),
  trigger: z.object({
    type: z.enum(["arrive", "leave", "time", "routine", "none"]),
    place: z.string().nullable().describe("id места из списка пользователя или null"),
    at: z.string().nullable().describe("Местное время YYYY-MM-DD HH:MM или null"),
    leadMin: z.number().nullable().describe("Для routine: за сколько минут до привычного события"),
  }),
  confidence: z.number().describe("0..1 — насколько уверенно понята фраза"),
});

const SYSTEM = `Ты разбираешь голосовые заметки для напоминалки на русском языке.
Определи, ЧТО нужно сделать или взять, и КОГДА напомнить:
- arrive — когда человек придёт в место (дом, работа, магазин…);
- leave — когда будет выходить из места («перед выходом», «уходя»);
- time — в конкретное время или дату («завтра в 9», «в пятницу», «через 20 минут»);
- routine — перед привычным событием из распорядка («перед вечерней прогулкой»);
- none — просто заметка без напоминания.
Если есть и место, и время («завтра, когда приду на работу»), выбери место, а время положи в at как «не раньше».
Время без даты считай ближайшим будущим. Не выдумывай пункты, которых нет во фразе.`;

async function parse(text: string, now: string, places: { id: string; name: string }[]) {
  const response = await client.messages.parse({
    model: "claude-opus-5-5",
    max_tokens: 2048,
    output_config: { effort: "low", format: zodOutputFormat(Reminder) }, // короткая задача: низкое усилие = быстро и дёшево
    system: SYSTEM,
    messages: [{
      role: "user",
      content: `Сейчас: ${now}\nМеста пользователя: ${places.map((p) => `${p.id} (${p.name})`).join(", ")}\nЗаметка: ${text}`,
    }],
  });
  // Отказ модели или неразобранный ответ — телефон останется на своём разборе правилами
  if (response.stop_reason === "refusal" || !response.parsed_output) return null;
  return response.parsed_output;
}

createServer(async (req, res) => {
  if (req.method !== "POST" || req.url !== "/parse") { res.writeHead(404).end(); return; }
  let body = "";
  for await (const chunk of req) body += chunk;
  try {
    const { text, now, places } = JSON.parse(body);
    if (typeof text !== "string" || text.length > 2000) throw new Error("bad text");
    const result = await parse(text, String(now), Array.isArray(places) ? places : []);
    res.writeHead(200, { "content-type": "application/json; charset=utf-8" }).end(JSON.stringify({ result }));
  } catch (err) {
    if (err instanceof Anthropic.RateLimitError) res.writeHead(429).end();
    else if (err instanceof Anthropic.APIError) res.writeHead(502).end();
    else res.writeHead(400).end();
  }
}).listen(8787, () => console.log("POST http://localhost:8787/parse"));
