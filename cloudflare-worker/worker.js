export default {
  async fetch(request, env) {
    const cors = {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type",
      "Content-Type": "application/json; charset=utf-8"
    };

    if (request.method === "OPTIONS") {
      return new Response(null, { headers: cors });
    }

    if (request.method === "GET") {
      return new Response(JSON.stringify({
        ok: true,
        service: "Royal AI Coach",
        message: "Sunucu çalışıyor."
      }), { headers: cors });
    }

    if (request.method !== "POST") {
      return new Response(JSON.stringify({ error: "Yalnızca POST desteklenir." }), {
        status: 405, headers: cors
      });
    }

    if (!env.GEMINI_API_KEY) {
      return new Response(JSON.stringify({ error: "Sunucu API anahtarı ayarlanmamış." }), {
        status: 500, headers: cors
      });
    }

    try {
      const body = await request.json();
      const imageBase64 = body.imageBase64;
      const mimeType = body.mimeType || "image/jpeg";

      if (typeof imageBase64 !== "string" || !imageBase64.length) {
        return new Response(JSON.stringify({ error: "Görüntü verisi eksik." }), {
          status: 400, headers: cors
        });
      }

      if (!["image/jpeg", "image/png", "image/webp"].includes(mimeType)) {
        return new Response(JSON.stringify({ error: "Desteklenmeyen görüntü türü." }), {
          status: 400, headers: cors
        });
      }

      if (imageBase64.length > 4_000_000) {
        return new Response(JSON.stringify({ error: "Görüntü çok büyük." }), {
          status: 413, headers: cors
        });
      }

      const prompt = `
Sen Clash Royale ekranını gören, otomatik hamle seçen bir oyun ajanısın.
Oyuncunun destesi: Evrimli Buz Ruhu, Kahraman Silahşör, Evrimli Top, Buz Golemi, Ateş Topu, Domuz Binicisi, Kütük, İskeletler.
Görüntüdeki dört eldeki kartı soldan sağa 0,1,2,3 olarak say. Elinde olmayan kartı oynatma.
Rakip baskısı varsa önce savun. İksir yetersizse, kartlar net görünmüyorsa veya doğru yerleşimden emin değilsen bekle.
Bir kart oynayacaksan yalnızca tek kart seç. card_slot, ekrandaki el kartının 0-3 arası sıra numarasıdır.
Yerleşim koordinatlarını görüntünün sol üst köşesinden yüzde olarak ver: target_x_pct ve target_y_pct 0-100 arası.
Kendi alanına savunma kartları için y yaklaşık 58-76; köprü/saldırı hedefi için y yaklaşık 35-55 kullan. Kart barına veya kulelerin çok üstüne dokunma.
Kartı tanıyamıyorsan, savaş alanını veya iksiri okuyamıyorsan ASLA tahmin etme.
Yalnızca şu JSON biçimlerinden birini döndür, başka hiçbir metin veya markdown yazma:
Hamle: {"action":"play","card_slot":0,"target_x_pct":50,"target_y_pct":65}
Bekle: {"action":"wait"}
`;

      const response = await fetch(
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": env.GEMINI_API_KEY
          },
          body: JSON.stringify({
            contents: [{
              parts: [
                { text: prompt },
                { inline_data: { mime_type: mimeType, data: imageBase64 } }
              ]
            }],
            generationConfig: {
              temperature: 0.1,
              responseMimeType: "application/json",
              maxOutputTokens: 80
            }
          })
        }
      );

      const result = await response.json();

      if (!response.ok) {
        return new Response(JSON.stringify({
          error: "Gemini isteği başarısız.",
          status: response.status,
          details: result.error?.message || "Bilinmeyen API hatası."
        }), { status: 502, headers: cors });
      }

      const answer = result.candidates?.[0]?.content?.parts
        ?.map(part => part.text || "")
        .join("")
        .trim();

      return new Response(JSON.stringify({
        ok: true,
        answer: answer || "Görüntüden net bir öneri çıkaramadım."
      }), { headers: cors });
    } catch (error) {
      return new Response(JSON.stringify({
        error: "İstek işlenemedi.",
        details: String(error?.message || error)
      }), { status: 500, headers: cors });
    }
  }
};