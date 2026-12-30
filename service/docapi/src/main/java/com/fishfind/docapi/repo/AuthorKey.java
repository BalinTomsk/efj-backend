package com.fishfind.docapi.repo;

/**
 * Who wrote an item, as a key an app can block by without learning the account (1.74.0, envfish-droid P4-07): the first
 * 128 bits of SHA-256 over the viewer's and the author's account ids. The same author always gives one viewer the same
 * key, across comments, catches and map dots; another viewer gets a different one. It cannot be turned back, because
 * account ids are random GUIDs. <b>Never change the formula</b>: phones keep these keys, and
 * every block would stop working.
 */
final class AuthorKey {

    private AuthorKey() {
    }

    /**
     * The SQL expression for the author in {@code column}; {@code NULL} for the viewer's own item, a missing author or
     * no viewer. Needs {@code @viewer UNIQUEIDENTIFIER} declared in the batch.
     */
    static String sql(String column) {
        return "CASE WHEN " + column + " <> @viewer THEN LOWER(CONVERT(char(32), HASHBYTES('SHA2_256', "
                + "CONVERT(char(36), @viewer) + ':' + CONVERT(char(36), " + column + ")), 2)) END";
    }
}
