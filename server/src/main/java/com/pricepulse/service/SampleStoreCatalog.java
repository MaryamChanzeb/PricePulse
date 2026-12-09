package com.pricepulse.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * The fixed range of the Sample Store "Zaydan Men &amp; Footwear" (SAMPLE DATA, not a real shop) with prepared prices:
 * regular, raised before a sale, the sale price of a fake discount (not below regular) and of a genuine one.
 */
public final class SampleStoreCatalog {

    public static final String STORE_NAME = "Zaydan Men & Footwear (Sample Store)";
    public static final String PATH = "/sample-store/zaydan/";

    /** photo: a free product photo (Unsplash License); the shop falls back to its own drawing when it cannot load. */
    public record Item(String sku, String title, String category, String description, BigDecimal regular,
                       BigDecimal raised, BigDecimal fakeSale, BigDecimal genuineSale, String photo) {
    }

    private static final java.util.Map<String, String> PHOTOS = java.util.Map.of(
            "leather-loafers", "https://images.unsplash.com/photo-1533867617858-e7b97e060509?w=600&h=600&fit=crop&q=75&auto=format&crop=entropy",
            "oxford-dress-shoes", "https://images.unsplash.com/photo-1502780742357-1a3abfe36d18?w=600&h=600&fit=crop&q=75&auto=format&crop=entropy",
            "runner-sneakers", "https://images.unsplash.com/photo-1491553895911-0055eca6402d?w=600&h=600&fit=crop&q=75&auto=format&crop=entropy",
            "peshawari-chappal", "https://images.unsplash.com/photo-1541377182189-74e4a4ea12e5?w=600&h=600&fit=crop&q=75&auto=format&crop=focalpoint&fp-x=.62&fp-y=.74&fp-z=1.35",
            "cotton-kurta", "https://images.unsplash.com/photo-1734418050767-1d0f3d98b3d9?w=600&h=600&fit=crop&q=75&auto=format&crop=entropy",
            "linen-shirt", "https://images.unsplash.com/photo-1580682312385-e94d8de1cf3c?w=600&h=600&fit=crop&q=75&auto=format&crop=entropy",
            "chino-trousers", "https://images.unsplash.com/photo-1721141898164-84549e17f6bb?w=600&h=600&fit=crop&q=75&auto=format&crop=focalpoint&fp-x=.5&fp-y=.82&fp-z=1.6",
            "wool-waistcoat", "https://images.unsplash.com/photo-1576533247967-79124db83e48?w=600&h=600&fit=crop&q=75&auto=format&crop=focalpoint&fp-x=.5&fp-y=.85&fp-z=1.5");

    // after PHOTOS: item() reads it
    public static final List<Item> ITEMS = List.of(
            item("leather-loafers", "Zaydan Leather Loafers", "Footwear", "Hand-finished cow leather, cushioned insole.",
                    6500, 8900, 6800, 4800),
            item("oxford-dress-shoes", "Zaydan Oxford Dress Shoes", "Footwear", "Cap-toe lace-ups for office and weddings.",
                    8500, 11500, 8900, 6200),
            item("runner-sneakers", "Zaydan Runner Sneakers", "Footwear", "Light mesh upper with a soft foam sole.",
                    5200, 7200, 5500, 3900),
            item("peshawari-chappal", "Zaydan Peshawari Chappal", "Footwear", "Classic cross-strap chappal with a tyre sole.",
                    3900, 5400, 4100, 2900),
            item("cotton-kurta", "Zaydan Cotton Kurta", "Clothing", "Soft washed cotton, straight cut, ban collar.",
                    3200, 4500, 3400, 2400),
            item("linen-shirt", "Zaydan Linen Shirt", "Clothing", "Breathable linen blend for Pakistani summers.",
                    3800, 5200, 3900, 2800),
            item("chino-trousers", "Zaydan Chino Trousers", "Clothing", "Stretch cotton twill, slim straight fit.",
                    3500, 4900, 3700, 2600),
            item("wool-waistcoat", "Zaydan Wool Waistcoat", "Clothing", "Tailored wool-blend waistcoat, five buttons.",
                    4800, 6600, 5000, 3500));

    private SampleStoreCatalog() {
    }

    public static Optional<Item> find(String sku) {
        return ITEMS.stream().filter(item -> item.sku().equals(sku)).findFirst();
    }

    private static Item item(String sku, String title, String category, String description, int regular, int raised,
                             int fakeSale, int genuineSale) {
        return new Item(sku, title, category, description, BigDecimal.valueOf(regular), BigDecimal.valueOf(raised),
                BigDecimal.valueOf(fakeSale), BigDecimal.valueOf(genuineSale), PHOTOS.get(sku));
    }
}
