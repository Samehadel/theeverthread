export const normalizeLabelName = (name: string) => name.normalize('NFC').trim();

export const labelKey = (name: string) => normalizeLabelName(name).toLowerCase();

export function validLabelName(name: string): boolean {
  return name.length <= 60 && !!name.replace(/[\s\p{Cf}]/gu, '') && !/\p{Cc}/u.test(name);
}
