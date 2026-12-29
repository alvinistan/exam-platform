/** "1. Cell Structure" in a numbered list reads "Cell Structure". */
export const unnumbered = (title: string) => title.replace(/^\d{1,2}[.)]\s+(?=\S)/, '');
