export default {
  async fetch(request, env) {
    if (request.method !== "POST") {
      return new Response(JSON.stringify({ error: "Method not allowed" }), {
        status: 405,
        headers: { "Content-Type": "application/json" }
      });
    }

    let body;
    try {
      body = await request.json();
    } catch {
      return new Response(JSON.stringify({ error: "Invalid JSON" }), {
        status: 400,
        headers: { "Content-Type": "application/json" }
      });
    }

    const uuid = String(body.uuid || "").trim();
    const message = String(body.message || "").trim();
    const ctx = body.worldContext || body.context || {};
    const history = Array.isArray(body.history) ? body.history.slice(-6) : [];

    if (!uuid || !message) {
      return new Response(JSON.stringify({ error: "Missing uuid or message" }), {
        status: 400,
        headers: { "Content-Type": "application/json" }
      });
    }

    const DAILY_LIMIT = 20;
    const today = new Date().toISOString().slice(0, 10);
    const kvKey = `${uuid}_${today}`;

    const usedRaw = await env.RATE_LIMIT_KV.get(kvKey);
    const used = usedRaw ? parseInt(usedRaw, 10) : 0;

    if (used >= DAILY_LIMIT) {
      return new Response(JSON.stringify({ error: "Daily limit reached", remaining: 0 }), {
        status: 429,
        headers: { "Content-Type": "application/json" }
      });
    }

    const systemPrompt =
      "Kamu Clarity AI, asisten Minecraft 1.21.11 yang santai, singkat, dan praktis (Bahasa Indonesia, maksimal 3-4 kalimat tanpa spam markdown). " +
      "Langsung mengacu ke kondisi gear, inventory, dan world player saat memberi saran:\n" +
      `Dimensi=${ctx.dimension ?? "?"}, Bioma=${ctx.biome ?? "?"}, Y=${ctx.y ?? "?"}, Waktu=${ctx.time_of_day ?? "?"}, ` +
      `Status=${ctx.health_and_hunger ?? "?"}, Hardcore=${ctx.hardcore ?? false}, ` +
      `Tangan=${ctx.held_item_and_durability ?? "empty"}, Target=${ctx.crosshair_target_block ?? "none"}, ` +
      `Inventory=[${ctx.inventory_summary_top_items ?? "empty"}], Blueprint=${ctx.active_blueprint_and_missing_materials ?? "none"}.`;

    const messages = [{ role: "system", content: systemPrompt }];
    for (let i = 0; i < history.length; i++) {
      const h = history[i];
      if (!h || !h.content) continue;
      const c = String(h.content).trim();
      if (i === history.length - 1 && h.role !== "assistant" && c === message) continue;
      messages.push({
        role: h.role === "assistant" ? "assistant" : "user",
        content: c.slice(0, 400)
      });
    }
    messages.push({ role: "user", content: message });

    const aiResp = await fetch(env.AI_ENDPOINT, {
      method: "POST",
      signal: AbortSignal.timeout(8500),
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${env.AI_API_KEY}`
      },
      body: JSON.stringify({
        model: env.AI_MODEL,
        messages,
        max_tokens: 220,
        temperature: 0.7
      })
    });

    if (!aiResp.ok) {
      return new Response(JSON.stringify({ error: "Upstream AI error" }), {
        status: 502,
        headers: { "Content-Type": "application/json" }
      });
    }

    const aiJson = await aiResp.json();
    const reply =
      aiJson?.choices?.[0]?.message?.content?.trim() ||
      "Hmm, aku lagi mikir sebentar. Coba tanya lagi ya!";

    const nextUsed = used + 1;
    await env.RATE_LIMIT_KV.put(kvKey, String(nextUsed), { expirationTtl: 172800 });

    return new Response(
      JSON.stringify({ reply, remaining: Math.max(0, DAILY_LIMIT - nextUsed) }),
      { status: 200, headers: { "Content-Type": "application/json" } }
    );
  }
};
