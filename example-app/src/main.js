import { HtmlPrint } from 'capacitor-html-print';

const logEl = document.getElementById('log');

const sampleHtml = `<!doctype html>
<html><head><meta charset="utf-8"><style>
  body { font-family: sans-serif; padding: 24px; }
  table { width: 100%; border-collapse: collapse; }
  th, td { border: 1px solid #999; padding: 6px 10px; text-align: left; }
</style></head><body>
  <h1>Invoice #1001</h1>
  <table>
    <tr><th>Item</th><th>Qty</th><th>Price</th></tr>
    <tr><td>Notebook</td><td>2</td><td>6.00</td></tr>
    <tr><td>Pen</td><td>10</td><td>5.00</td></tr>
    <tr><td>Stapler</td><td>1</td><td>12.50</td></tr>
  </table>
  <p dir="rtl" lang="ar">مرحبا بالعالم</p>
</body></html>`;

function demo(id, call) {
  document.getElementById(id).addEventListener('click', async () => {
    logEl.textContent = 'Running...';
    try {
      const result = await call();
      logEl.textContent = JSON.stringify(result);
    } catch (error) {
      logEl.textContent = `${error.code}: ${error.message}`;
    }
  });
}

demo('print-html', () => HtmlPrint.printHtml({ html: sampleHtml, jobName: 'Example HTML' }));
demo('print-letter', () =>
  HtmlPrint.printHtml({ html: sampleHtml, jobName: 'Example HTML', paper: 'letter' }));
demo('print-page', () => HtmlPrint.printUrl({ url: 'https://example.com/' }));
demo('print-pdf', () =>
  HtmlPrint.printUrl({
    url: 'https://www.w3.org/WAI/ER/tests/xhtml/testfiles/resources/pdf/dummy.pdf',
  }));
demo('prepare', () =>
  HtmlPrint.printHtml({
    html: '<body></body>',
    prepareScript:
      "await new Promise((r) => setTimeout(r, 300)); document.body.innerHTML = '<h1>Added by prepareScript</h1>';",
  }));
demo('empty', () => HtmlPrint.printHtml({ html: '<body>   </body>' }));
demo('broken', () =>
  HtmlPrint.printHtml({ html: '<p>x</p>', prepareScript: "throw new Error('demo failure');" }));
demo('notfound', () =>
  HtmlPrint.printUrl({ url: 'https://example.com/this-page-does-not-exist-404' }));
demo('invalid', () => HtmlPrint.printHtml({ html: '<p>x</p>', paper: 'legal' }));
demo('backdrop', () =>
  HtmlPrint.printHtml({ html: sampleHtml, loader: { backdropColor: '#1E88E599' } }));
demo('nooverlay', () => HtmlPrint.printHtml({ html: sampleHtml, loader: false }));
