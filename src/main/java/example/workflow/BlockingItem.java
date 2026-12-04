package example.workflow;

/**
 * One blocking item of a migration report.
 *
 * @param category one of {@link #ACTIVE_STEP_REMOVED}, {@link #ACTIVE_STEP_TYPE_CHANGED},
 *                 {@link #OUTPUT_SHAPE_CHANGED}
 * @param stepId   the step the blocker refers to
 */
public record BlockingItem(String category, String stepId) {

    public static final String ACTIVE_STEP_REMOVED = "active_step_removed";
    public static final String ACTIVE_STEP_TYPE_CHANGED = "active_step_type_changed";
    public static final String OUTPUT_SHAPE_CHANGED = "output_shape_changed";

    public BlockingItem {
        if (category == null || stepId == null) {
            throw new IllegalArgumentException("blocker category and stepId must not be null");
        }
    }

    /**
     * Total ordering required by the specification: categories first in UTF-8 byte order
     * (the category constants are ASCII, so {@link String#compareTo} agrees with byte order),
     * then step ids in lexicographic order.
     */
    public static java.util.Comparator<BlockingItem> ordering() {
        return java.util.Comparator.comparing(BlockingItem::category)
                .thenComparing(BlockingItem::stepId);
    }
}
