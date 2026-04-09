declare module "qrcode-terminal" {
  function generate(
    text: string,
    options?: { small?: boolean },
    callback?: (qrcode: string) => void
  ): void;
  export default { generate };
}
