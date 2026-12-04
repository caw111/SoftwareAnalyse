package cn.edu.group2.academic;

/** SQL expressions share the version contract; callers supply internal column expressions and a validated long. */
final class InstitutionSql {
    private InstitutionSql() {}
    static String canonical(String column,long revision) {
        return "COALESCE((SELECT im.canonical_id FROM institution_identity_revision im WHERE im.institution_id="+column+" AND im.revision<="+revision+" AND (im.valid_to IS NULL OR im.valid_to>"+revision+")),"+column+")";
    }
    static String name(String id,long revision) {
        return "COALESCE((SELECT ip.name FROM institution_revision ip WHERE ip.id="+id+" AND ip.revision<="+revision+" AND (ip.valid_to IS NULL OR ip.valid_to>"+revision+")),(SELECT io.name FROM institution io WHERE io.id="+id+"))";
    }
}
