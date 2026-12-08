package com.jarvis.assistant.website.engine

data class WebsiteBundle(
    val files: Map<String, String>,
    val entryFile: String,
    val spec: WebsiteSpec,
    val composition: WebsiteComposition
) {
    fun html(): String = files[entryFile].orEmpty()
}

class WebsiteCompiler {
    fun compile(spec: WebsiteSpec, composition: WebsiteComposition): WebsiteBundle {
        val css = buildCss(composition)
        val js = buildJs(spec, composition)
        val html = buildHtml(spec, composition, css, js)
        return WebsiteBundle(
            files = mapOf("index.html" to html),
            entryFile = "index.html",
            spec = spec,
            composition = composition
        )
    }

    private fun buildHtml(
        spec: WebsiteSpec,
        composition: WebsiteComposition,
        css: String,
        js: String
    ): String {
        val title = escape(spec.businessName)
        val description = escape(spec.description.ifBlank { "${spec.businessName} official website" })
        val navItems = composition.sections.take(5).joinToString(separator = "\n") { section ->
            """          <a href="#${section.anchor}" class="nav-link">${escape(section.title)}</a>"""
        }
        val sections = composition.sections.joinToString(separator = "\n") { renderSection(it, spec, composition) }
        val attribution = composition.assets.joinToString(separator = " · ") { escape(it.attribution) }
        val formBlock = renderForm(spec)
        return """
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>$title</title>
  <meta name="description" content="$description">
  <meta name="theme-color" content="hsl(${composition.designFamily.palette.primaryHue} 72% 45%)">
  <style>
$css
  </style>
</head>
<body>
  <a class="skip-link" href="#main">Skip to content</a>
  <header class="site-header" data-motion="nav-reveal">
    <nav class="nav-shell" aria-label="Primary">
      <a class="brand-mark" href="#top" aria-label="$title home">
        <span class="brand-symbol" aria-hidden="true">${escape(spec.businessName.take(1).uppercase())}</span>
        <span>${escape(spec.businessName)}</span>
      </a>
      <button class="nav-toggle" type="button" aria-expanded="false" aria-controls="primary-navigation">Menu</button>
      <div class="nav-links" id="primary-navigation">
$navItems
      </div>
      <a class="nav-cta" href="#contact">${escape(spec.primaryCallToAction)}</a>
    </nav>
  </header>

  <main id="main">
    <section id="top" class="hero hero-${composition.heroPattern}" aria-labelledby="hero-title">
      <div class="hero-copy" data-motion="hero-copy">
        <p class="eyebrow">${escape(composition.designFamily.name)}</p>
        <h1 id="hero-title">${escape(spec.headline)}</h1>
        <p class="hero-lede">${escape(spec.description)}</p>
        <div class="hero-actions">
          <a class="button primary" href="#contact">${escape(spec.primaryCallToAction)}</a>
          <a class="button secondary" href="#${composition.sections.firstOrNull()?.anchor ?: "features"}">Explore the experience</a>
        </div>
      </div>
      <div class="hero-visual" data-motion="${composition.motionRecipes.firstOrNull()?.id ?: "cinematic-hero-reveal"}">
        ${renderHeroVisual(spec, composition)}
      </div>
    </section>

    <section class="proof-strip" aria-label="Highlights">
      ${spec.contentHighlights.take(4).joinToString(separator = "\n") { "<span>${escape(it)}</span>" }}
    </section>

$sections

$formBlock
  </main>

  <footer class="site-footer">
    <div>
      <strong>${escape(spec.businessName)}</strong>
      <p>${escape(spec.description)}</p>
    </div>
    <div class="footer-links" aria-label="Footer navigation">
      <a href="#top">Top</a>
      <a href="#contact">Contact</a>
      <a href="mailto:hello@example.com">hello@example.com</a>
    </div>
    <small>Asset notes: $attribution</small>
  </footer>

  <script>
$js
  </script>
</body>
</html>
        """.trimIndent()
    }

    private fun renderHeroVisual(spec: WebsiteSpec, composition: WebsiteComposition): String {
        val photo = composition.assets.firstOrNull { it.type == WebsiteAssetType.PHOTO }
        return when {
            spec.features.contains(WebsiteFeature.THREE_D) -> """
        <div class="scene-shell" data-webgl-fallback="true">
          <div class="orb orb-a"></div>
          <div class="orb orb-b"></div>
          <div class="product-object" aria-label="Interactive product preview">
            <span>${escape(spec.businessName.take(2).uppercase())}</span>
          </div>
          <p class="scene-caption">Adaptive 3D-style preview with CSS fallback for no-WebGL devices.</p>
        </div>
            """.trimIndent()
            photo != null -> """
        <figure class="image-stage">
          <img src="${photo.sourceUrl}" alt="${escape(photo.title)}" loading="lazy">
          <figcaption>${escape(photo.title)}</figcaption>
        </figure>
            """.trimIndent()
            else -> """
        <div class="abstract-stage" aria-label="Abstract brand composition">
          <span></span><span></span><span></span>
        </div>
            """.trimIndent()
        }
    }

    private fun renderSection(
        section: WebsiteSectionPlan,
        spec: WebsiteSpec,
        composition: WebsiteComposition
    ): String {
        val cards = section.points.joinToString(separator = "\n") { point ->
            """
        <article class="feature-card" data-motion="card-rise">
          <span class="card-kicker">${escape(section.title)}</span>
          <h3>${escape(point)}</h3>
          <p>${escape(section.detail)}</p>
          <a href="#contact" aria-label="Learn more about ${escape(point)}">Learn more</a>
        </article>
            """.trimIndent()
        }
        return """
    <section id="${section.anchor}" class="content-section section-${section.layout}" aria-labelledby="${section.anchor}-title">
      <div class="section-heading">
        <p class="eyebrow">${escape(composition.designFamily.category.name.lowercase().replaceFirstChar { it.titlecase() })}</p>
        <h2 id="${section.anchor}-title">${escape(section.title)}</h2>
        <p>${escape(section.detail)}</p>
      </div>
      <div class="card-grid">
$cards
      </div>
    </section>
        """.trimIndent()
    }

    private fun renderForm(spec: WebsiteSpec): String {
        val hasCheckout = spec.features.contains(WebsiteFeature.ECOMMERCE)
        val commerceNote = if (hasCheckout) {
            """
      <p class="integration-note" role="note">Checkout is prepared as an integration boundary. Connect a real payment provider before accepting live payments.</p>
            """.trimIndent()
        } else {
            ""
        }
        return """
    <section id="contact" class="contact-panel" aria-labelledby="contact-title">
      <div>
        <p class="eyebrow">Start</p>
        <h2 id="contact-title">Tell ${escape(spec.businessName)} what you need</h2>
        <p>Every form field validates in the browser and shows a clear success state without claiming a backend integration.</p>
      </div>
      <form class="lead-form" novalidate>
        <label>
          Name
          <input name="name" autocomplete="name" minlength="2" required>
          <span class="field-error">Enter at least 2 characters.</span>
        </label>
        <label>
          Email
          <input name="email" type="email" autocomplete="email" required>
          <span class="field-error">Enter a valid email address.</span>
        </label>
        <label>
          Message
          <textarea name="message" rows="4" minlength="10" required></textarea>
          <span class="field-error">Write at least 10 characters.</span>
        </label>
        <button class="button primary" type="submit">Send request</button>
        <p class="form-status" role="status" aria-live="polite"></p>
$commerceNote
      </form>
    </section>
        """.trimIndent()
    }

    private fun buildCss(composition: WebsiteComposition): String {
        val palette = composition.designFamily.palette
        val font = composition.designFamily.typography
        return """
:root {
  color-scheme: ${composition.designFamily.colorScheme};
  --hue-primary: ${palette.primaryHue};
  --hue-secondary: ${palette.secondaryHue};
  --bg: hsl(var(--hue-primary) ${palette.backgroundSaturation}% ${palette.backgroundLightness}%);
  --panel: hsl(var(--hue-primary) ${palette.panelSaturation}% ${palette.panelLightness}% / 0.86);
  --text: hsl(${palette.textHue} ${palette.textSaturation}% ${palette.textLightness}%);
  --muted: hsl(${palette.textHue} ${palette.textSaturation}% ${palette.mutedLightness}%);
  --accent: hsl(var(--hue-secondary) ${palette.accentSaturation}% ${palette.accentLightness}%);
  --accent-strong: hsl(var(--hue-secondary) 92% 42%);
  --border: hsl(var(--hue-primary) 20% 50% / 0.22);
  --shadow: 0 24px 80px hsl(var(--hue-primary) 60% 10% / 0.24);
  --radius: ${composition.designFamily.radius}px;
  --space: clamp(1rem, 2.5vw, 2.5rem);
  font-family: ${font.bodyStack};
}
* { box-sizing: border-box; }
html { scroll-behavior: smooth; }
body {
  margin: 0;
  min-width: 320px;
  background:
    radial-gradient(circle at 18% 14%, hsl(var(--hue-secondary) 90% 62% / 0.26), transparent 32rem),
    linear-gradient(135deg, var(--bg), hsl(var(--hue-primary) ${palette.backgroundSaturation}% ${palette.backgroundLightness + 6}%));
  color: var(--text);
  font-family: ${font.bodyStack};
  overflow-x: hidden;
}
body::before {
  content: "";
  position: fixed;
  inset: 0;
  pointer-events: none;
  background-image: linear-gradient(115deg, transparent, hsl(var(--hue-secondary) 70% 60% / 0.08), transparent);
  mix-blend-mode: soft-light;
}
a { color: inherit; text-decoration: none; }
img { max-width: 100%; display: block; }
.skip-link { position: absolute; left: 1rem; top: -5rem; padding: .75rem 1rem; background: var(--accent); color: var(--bg); border-radius: 999px; z-index: 20; }
.skip-link:focus { top: 1rem; }
.site-header { position: sticky; top: 0; z-index: 10; backdrop-filter: blur(18px); background: hsl(var(--hue-primary) 28% ${palette.backgroundLightness}% / 0.76); border-bottom: 1px solid var(--border); }
.nav-shell { min-height: 72px; width: min(1180px, calc(100% - 2rem)); margin: auto; display: flex; align-items: center; justify-content: space-between; gap: 1rem; }
.brand-mark, .nav-cta, .button, .nav-toggle { min-height: 44px; display: inline-flex; align-items: center; justify-content: center; }
.brand-mark { gap: .75rem; font-weight: 800; letter-spacing: -.03em; }
.brand-symbol { width: 42px; height: 42px; border-radius: ${composition.designFamily.symbolRadius}px; background: var(--accent); color: var(--bg); display: grid; place-items: center; }
.nav-links { display: flex; align-items: center; gap: .4rem; }
.nav-link, .nav-cta { padding: .75rem 1rem; border-radius: 999px; color: var(--muted); }
.nav-link:hover, .nav-link:focus-visible { color: var(--text); background: hsl(var(--hue-primary) 20% 60% / 0.12); }
.nav-cta, .button.primary { background: var(--accent); color: hsl(var(--hue-primary) 40% 9%); font-weight: 800; box-shadow: 0 10px 30px hsl(var(--hue-secondary) 70% 45% / 0.26); }
.nav-toggle { display: none; border: 1px solid var(--border); background: var(--panel); color: var(--text); border-radius: 999px; padding-inline: 1rem; }
.hero { width: min(1180px, calc(100% - 2rem)); margin: auto; min-height: calc(100vh - 72px); display: grid; grid-template-columns: minmax(0, 1.02fr) minmax(300px, .98fr); align-items: center; gap: clamp(2rem, 6vw, 5rem); padding: clamp(4rem, 10vw, 7rem) 0; }
.eyebrow { margin: 0 0 1rem; color: var(--accent); text-transform: uppercase; letter-spacing: .16em; font-size: .78rem; font-weight: 900; }
h1, h2, h3 { font-family: ${font.headingStack}; line-height: .95; letter-spacing: ${font.letterSpacing}; margin: 0; }
h1 { font-size: clamp(3.2rem, 10vw, 8.6rem); max-width: 11ch; }
h2 { font-size: clamp(2.2rem, 5vw, 5rem); max-width: 12ch; }
h3 { font-size: clamp(1.25rem, 2vw, 1.75rem); line-height: 1.1; }
.hero-lede, .section-heading p, .site-footer p { color: var(--muted); font-size: clamp(1rem, 1.5vw, 1.25rem); line-height: 1.7; max-width: 62ch; }
.hero-actions { display: flex; flex-wrap: wrap; gap: .9rem; margin-top: 2rem; }
.button { border: 0; border-radius: 999px; padding: .9rem 1.25rem; cursor: pointer; transition: transform .25s ease, background .25s ease; }
.button:hover { transform: translateY(-2px); }
.button.secondary { border: 1px solid var(--border); background: var(--panel); color: var(--text); }
.hero-visual { min-height: 520px; border-radius: calc(var(--radius) * 1.4); background: linear-gradient(150deg, var(--panel), hsl(var(--hue-secondary) 90% 60% / 0.16)); box-shadow: var(--shadow); border: 1px solid var(--border); overflow: hidden; position: relative; }
.image-stage, .abstract-stage, .scene-shell { height: 100%; min-height: 520px; margin: 0; position: relative; display: grid; place-items: center; }
.image-stage img { width: 100%; height: 100%; object-fit: cover; filter: saturate(${composition.designFamily.imageSaturation}); }
.image-stage figcaption, .scene-caption { position: absolute; left: 1rem; bottom: 1rem; padding: .65rem .85rem; border-radius: 999px; background: hsl(var(--hue-primary) 30% 9% / 0.7); color: white; font-size: .85rem; }
.product-object { width: min(54vw, 340px); aspect-ratio: 1; border-radius: ${composition.designFamily.objectRadius}px; background: conic-gradient(from 180deg, var(--accent), hsl(var(--hue-primary) 80% 70%), hsl(var(--hue-secondary) 90% 44%), var(--accent)); display: grid; place-items: center; transform: rotateX(58deg) rotateZ(-30deg); box-shadow: 0 35px 90px hsl(var(--hue-secondary) 90% 34% / .32); animation: object-float 7s ease-in-out infinite; }
.product-object span { font-size: 4rem; font-weight: 950; color: hsl(var(--hue-primary) 50% 8%); }
.orb { position: absolute; width: 11rem; aspect-ratio: 1; border-radius: 999px; filter: blur(3px); background: hsl(var(--hue-secondary) 90% 62% / 0.35); }
.orb-a { top: 10%; left: 12%; } .orb-b { right: 9%; bottom: 14%; }
.proof-strip { width: min(1180px, calc(100% - 2rem)); margin: 0 auto 4rem; display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: .8rem; }
.proof-strip span { min-height: 70px; display: flex; align-items: center; padding: 1rem; border: 1px solid var(--border); border-radius: var(--radius); background: var(--panel); color: var(--muted); }
.content-section, .contact-panel, .site-footer { width: min(1180px, calc(100% - 2rem)); margin: auto; padding: clamp(4rem, 9vw, 7rem) 0; }
.section-heading { display: grid; gap: 1rem; margin-bottom: 2rem; }
.card-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 1rem; }
.feature-card { min-height: 260px; display: flex; flex-direction: column; gap: 1rem; padding: clamp(1.1rem, 2.4vw, 2rem); border-radius: var(--radius); background: var(--panel); border: 1px solid var(--border); box-shadow: 0 14px 40px hsl(var(--hue-primary) 55% 10% / .10); }
.feature-card p { color: var(--muted); line-height: 1.65; }
.feature-card a { margin-top: auto; min-height: 44px; display: inline-flex; align-items: center; color: var(--accent); font-weight: 800; }
.card-kicker { color: var(--accent); font-size: .78rem; font-weight: 900; text-transform: uppercase; letter-spacing: .12em; }
.contact-panel { display: grid; grid-template-columns: .9fr 1.1fr; gap: 2rem; align-items: start; }
.lead-form { display: grid; gap: 1rem; padding: clamp(1.1rem, 3vw, 2rem); background: var(--panel); border: 1px solid var(--border); border-radius: var(--radius); }
label { display: grid; gap: .45rem; font-weight: 800; }
input, textarea { min-height: 44px; width: 100%; border: 1px solid var(--border); border-radius: calc(var(--radius) * .48); background: hsl(var(--hue-primary) 25% 96% / 0.08); color: var(--text); padding: .9rem 1rem; font: inherit; }
.field-error { display: none; color: hsl(8 85% 58%); font-size: .86rem; }
.is-invalid + .field-error { display: block; }
.form-status { min-height: 1.5rem; color: var(--accent); font-weight: 800; }
.integration-note { color: var(--muted); border: 1px dashed var(--border); padding: .8rem; border-radius: calc(var(--radius) * .5); }
.site-footer { border-top: 1px solid var(--border); display: grid; grid-template-columns: 1fr auto; gap: 1rem; color: var(--muted); }
.footer-links { display: flex; gap: 1rem; flex-wrap: wrap; }
.site-footer small { grid-column: 1 / -1; }
@keyframes object-float { 0%,100% { transform: rotateX(58deg) rotateZ(-30deg) translateY(0); } 50% { transform: rotateX(54deg) rotateZ(-22deg) translateY(-18px); } }
@media (max-width: 820px) {
  .nav-toggle { display: inline-flex; }
  .nav-links { position: fixed; inset: 72px 1rem auto; display: none; flex-direction: column; align-items: stretch; padding: 1rem; background: var(--panel); border: 1px solid var(--border); border-radius: var(--radius); box-shadow: var(--shadow); }
  .nav-links.is-open { display: flex; }
  .nav-cta { display: none; }
  .hero, .contact-panel, .site-footer { grid-template-columns: 1fr; }
  .hero { min-height: auto; }
  .hero-visual, .image-stage, .abstract-stage, .scene-shell { min-height: 360px; }
  .proof-strip, .card-grid { grid-template-columns: 1fr; }
  h1 { max-width: 9ch; }
}
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after { animation-duration: .001ms !important; animation-iteration-count: 1 !important; scroll-behavior: auto !important; transition-duration: .001ms !important; }
}
        """.trimIndent()
    }

    private fun buildJs(spec: WebsiteSpec, composition: WebsiteComposition): String {
        val motionIds = composition.motionRecipes.joinToString(separator = ",") { "\"${it.id}\"" }
        return """
(function () {
  const navToggle = document.querySelector(".nav-toggle");
  const navLinks = document.querySelector(".nav-links");
  if (navToggle && navLinks) {
    navToggle.addEventListener("click", function () {
      const open = navLinks.classList.toggle("is-open");
      navToggle.setAttribute("aria-expanded", String(open));
    });
  }

  const prefersReducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  const selectedMotion = [$motionIds];
  if (!prefersReducedMotion && "IntersectionObserver" in window) {
    const observer = new IntersectionObserver(function (entries) {
      entries.forEach(function (entry) {
        if (entry.isIntersecting) {
          entry.target.classList.add("is-visible");
          observer.unobserve(entry.target);
        }
      });
    }, { threshold: 0.18 });
    document.querySelectorAll("[data-motion], .feature-card").forEach(function (item) {
      item.style.transform = "translateY(18px)";
      item.style.opacity = "0";
      item.style.transition = "opacity 600ms ease, transform 600ms ease";
      observer.observe(item);
    });
    const style = document.createElement("style");
    style.textContent = ".is-visible{opacity:1!important;transform:none!important}";
    document.head.appendChild(style);
  }

  document.querySelectorAll(".feature-card").forEach(function (card) {
    card.addEventListener("pointermove", function (event) {
      if (prefersReducedMotion) return;
      const rect = card.getBoundingClientRect();
      const x = ((event.clientX - rect.left) / rect.width - 0.5) * 8;
      const y = ((event.clientY - rect.top) / rect.height - 0.5) * -8;
      card.style.transform = "rotateY(" + x + "deg) rotateX(" + y + "deg)";
    });
    card.addEventListener("pointerleave", function () {
      card.style.transform = "";
    });
  });

  document.querySelectorAll(".lead-form").forEach(function (form) {
    form.addEventListener("submit", function (event) {
      event.preventDefault();
      let valid = true;
      form.querySelectorAll("input, textarea").forEach(function (field) {
        const fieldValid = field.checkValidity();
        field.classList.toggle("is-invalid", !fieldValid);
        valid = valid && fieldValid;
      });
      const status = form.querySelector(".form-status");
      if (status) {
        status.textContent = valid
          ? "Request captured locally. Connect a backend endpoint to send it."
          : "Please fix the highlighted fields.";
      }
    });
  });

  window.JarvisWebsiteRuntime = {
    businessName: "${escapeJs(spec.businessName)}",
    category: "${spec.category.name}",
    designFamily: "${escapeJs(composition.designFamily.id)}",
    motionRecipes: selectedMotion
  };
})();
        """.trimIndent()
    }

    private fun escape(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private fun escapeJs(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}
