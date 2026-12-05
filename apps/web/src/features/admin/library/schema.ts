import { z } from 'zod';
import { MATERIAL_TYPES, type MaterialType } from './api';

const optional = (max: number) => z.string().trim().max(max, `Use ${max} characters or fewer.`);

/** The details shared by every file in an upload, also used when editing a material. */
export const detailsSchema = z.object({
  curriculumId: z.string().min(1, 'Choose a curriculum.'),
  type: z.enum(MATERIAL_TYPES.map((t) => t.value) as [MaterialType, ...MaterialType[]]),
  source: z.string().trim().min(2, 'Say where the file came from.').max(500, 'Use 500 characters or fewer.'),
  licence: z.string().trim().min(2, 'Say what allows you to use it, e.g. “Licensed for the school”.').max(500),
  author: optional(200),
  publisher: optional(200),
  edition: optional(60),
  publicationYear: z
    .string()
    .trim()
    .regex(/^$|^(19|20)\d{2}$|^2100$/, 'Use a year such as 2024.'),
  notes: optional(2000),
});
export type DetailsValues = z.infer<typeof detailsSchema>;
