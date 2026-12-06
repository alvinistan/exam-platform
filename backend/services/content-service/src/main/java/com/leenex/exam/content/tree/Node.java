package com.leenex.exam.content.tree;

import java.util.UUID;

/**
 * One item of a lesson tree.
 *
 * @param depth        its level, 0 = top
 * @param state        DRAFT (admins only), PUBLISHED, HIDDEN or ARCHIVED; students see a node only when it and every
 *                     ancestor are PUBLISHED
 * @param freeOverride only on the chapter level: null = follow the category's free rule, true = always free,
 *                     false = always needs a plan
 */
public record Node(UUID id, UUID parentId, UUID typeId, int depth, String title, String slug, String description,
                   int position, String externalId, String state, Boolean freeOverride, int version) {

    public boolean published() {
        return "PUBLISHED".equals(state);
    }
}
