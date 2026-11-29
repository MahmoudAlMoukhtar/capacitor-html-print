export interface HtmlPrintPlugin {
  echo(options: { value: string }): Promise<{ value: string }>;
}
