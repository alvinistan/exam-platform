-- A level whose items are parts of the item above them, such as AS Level and A Level under one subject. Chapters keep one
-- numbering and one free allowance across the parts, as if the subject had not been divided. It sits just above the
-- chapter level, so there is at most one.
ALTER TABLE node_type ADD COLUMN divides_parent boolean NOT NULL DEFAULT false CHECK (NOT divides_parent OR depth > 0);
CREATE UNIQUE INDEX node_type_one_part_level ON node_type (category_id) WHERE divides_parent;
