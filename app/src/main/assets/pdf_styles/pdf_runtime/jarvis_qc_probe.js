/**
 * JARVIS Pre-Flight DOM Quality Control Probe
 * Execute inside Android WebView via `webView.evaluateJavascript(probeJs) { json -> ... }`
 * right before invoking PrintDocumentAdapter / PDF compilation.
 */
(function runJarvisPdfQcProbe() {
  const issues = [];
  const docWidth = document.documentElement.clientWidth;

  // 1. Horizontal overflow / clipping check
  document.querySelectorAll('table, pre, .formula-box, .card, svg, img').forEach((el, idx) => {
    const rect = el.getBoundingClientRect();
    if (rect.width > docWidth + 4) {
      issues.push({
        code: 'HORIZONTAL_OVERFLOW',
        severity: 'CRITICAL',
        element: el.tagName + (el.className ? '.' + String(el.className).trim().replace(/\s+/g, '.') : '') + '#' + idx,
        detail: `Width ${Math.round(rect.width)}px exceeds viewport ${docWidth}px`,
        autoFixHint: 'Wrap table in compact font-size or enable word-break/max-width:100%.'
      });
    }
  });

  // 2. Broken / unloaded images or aspect-ratio distortion
  document.querySelectorAll('img').forEach((img, idx) => {
    if (!img.complete || img.naturalWidth === 0) {
      issues.push({
        code: 'BROKEN_IMAGE',
        severity: 'CRITICAL',
        element: `img#${idx}`,
        detail: `Image failed to load: ${img.getAttribute('src')}`,
        autoFixHint: 'Verify local file URI or embed as base64 data URI.'
      });
    } else {
      const natRatio = img.naturalWidth / img.naturalHeight;
      const renRatio = img.clientWidth / (img.clientHeight || 1);
      if (Math.abs(natRatio - renRatio) / natRatio > 0.08) {
        issues.push({
          code: 'IMAGE_DISTORTION',
          severity: 'WARNING',
          element: `img#${idx}`,
          detail: `Aspect ratio distorted (natural ${natRatio.toFixed(2)} vs rendered ${renRatio.toFixed(2)})`,
          autoFixHint: 'Set height: auto; object-fit: contain;'
        });
      }
    }
  });

  // 3. Raw unrendered LaTeX / KaTeX error check
  const bodyText = document.body ? document.body.innerText : '';
  const rawLatexPatterns = [/\$\$[^$]+\$\$/, /\\frac\{/, /\\begin\{aligned\}/, /\\ce\{/];
  rawLatexPatterns.forEach((rx) => {
    if (rx.test(bodyText)) {
      issues.push({
        code: 'RAW_LATEX_LEAK',
        severity: 'CRITICAL',
        element: 'document.body',
        detail: `Unrendered LaTeX pattern detected: ${rx.source}`,
        autoFixHint: 'Run KaTeX auto-render before triggering PDF export.'
      });
    }
  });

  const katexErrors = document.querySelectorAll('.katex-error');
  if (katexErrors.length > 0) {
    issues.push({
      code: 'KATEX_PARSE_ERROR',
      severity: 'CRITICAL',
      element: '.katex-error',
      detail: `${katexErrors.length} KaTeX equation(s) failed to parse.`,
      autoFixHint: 'Fix invalid LaTeX syntax in flagged equation nodes.'
    });
  }

  // 4. Unicode replacement character (tofu / encoding corruption) check
  if (bodyText.includes('\uFFFD')) {
    issues.push({
      code: 'UNICODE_CORRUPTION',
      severity: 'CRITICAL',
      element: 'document.body',
      detail: 'Unicode replacement character (U+FFFD) found in rendered text.',
      autoFixHint: 'Ensure UTF-8 encoding and bundled Noto font fallback.'
    });
  }

  // 5. Multi-page table header check
  document.querySelectorAll('table').forEach((tbl, idx) => {
    const rows = tbl.querySelectorAll('tr').length;
    if (rows > 6 && !tbl.querySelector('thead')) {
      issues.push({
        code: 'MISSING_THEAD',
        severity: 'WARNING',
        element: `table#${idx}`,
        detail: `Long table (${rows} rows) missing <thead> for repeating headers.`,
        autoFixHint: 'Wrap header row inside <thead>.'
      });
    }
  });

  const summary = {
    passed: issues.filter(i => i.severity === 'CRITICAL').length === 0,
    criticalCount: issues.filter(i => i.severity === 'CRITICAL').length,
    warningCount: issues.filter(i => i.severity === 'WARNING').length,
    wordCount: bodyText.trim().split(/\s+/).filter(Boolean).length,
    headingCount: document.querySelectorAll('h1, h2, h3').length,
    tableCount: document.querySelectorAll('table').length,
    figureCount: document.querySelectorAll('figure, svg').length,
    issues: issues
  };

  return JSON.stringify(summary);
})();
