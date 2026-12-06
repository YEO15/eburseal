package tn.supcom.eburseal.template;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A background is stored at least at the size of an A4 page at 300 dpi (room for the engine's layers). */
class TemplatePrintSizeTest {

    @Test
    void aTemplateSavedAt150DpiIsEnlargedToA4At300Dpi() {
        BufferedImage page = TemplateService.printSize(new BufferedImage(1754, 1240, BufferedImage.TYPE_INT_RGB));
        assertEquals(TemplateService.MIN_LONG_SIDE, page.getWidth());
        assertEquals(2480, page.getHeight(), 1);           // proportions kept
    }

    @Test
    void aPortraitTemplateIsEnlargedOnItsLongSide() {
        BufferedImage page = TemplateService.printSize(new BufferedImage(1240, 1754, BufferedImage.TYPE_INT_RGB));
        assertEquals(TemplateService.MIN_LONG_SIDE, page.getHeight());
    }

    @Test
    void aLargeTemplateIsKeptAsItIs() {
        BufferedImage large = new BufferedImage(4961, 3508, BufferedImage.TYPE_INT_RGB);
        assertSame(large, TemplateService.printSize(large));
    }

    @Test
    void theEnlargedPageHoldsTheSeal() {
        // Room the seal reserves (task 3: 48 960 blocks of 8 x 8), whatever the template's size.
        BufferedImage page = TemplateService.printSize(new BufferedImage(1000, 707, BufferedImage.TYPE_INT_RGB));
        assertTrue((page.getWidth() / 8) * (page.getHeight() / 8) >= 48_960);
    }
}
