package com.pricepulse.tracker;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The tracker obeys each shop's robots.txt. */
class RobotsRulesTest {

    @Test
    void disallowedPathsAreNotReadAndTheLongestRuleWins() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /checkout
                Disallow: /products/
                Allow: /products/public-
                """, "pricepulse");

        assertThat(rules.allows("/products/smart-watch")).isFalse();
        assertThat(rules.allows("/products/public-watch")).isTrue(); // longer Allow beats shorter Disallow
        assertThat(rules.allows("/checkout?step=1")).isFalse();
        assertThat(rules.allows("/about")).isTrue();
    }

    @Test
    void aGroupWrittenForPricePulseIsUsedInsteadOfTheGeneralOne() {
        RobotsRules rules = RobotsRules.parse("""
                User-agent: *
                Disallow: /

                User-agent: PricePulse
                Disallow: /cart
                """, "pricepulse");

        assertThat(rules.allows("/products/a")).isTrue();
        assertThat(rules.allows("/cart")).isFalse();
    }

    @Test
    void wildcardsEndMarksAndSitemapsAreUnderstood() {
        RobotsRules rules = RobotsRules.parse("""
                # comment
                User-agent: *
                Disallow: /*?sort=
                Disallow: /*.pdf$
                Sitemap: https://shop.pk/sitemap_index.xml
                """, "pricepulse");

        assertThat(rules.allows("/shoes?sort=price")).isFalse();
        assertThat(rules.allows("/manual.pdf")).isFalse();
        assertThat(rules.allows("/manual.pdf.html")).isTrue();
        assertThat(rules.sitemaps()).containsExactly("https://shop.pk/sitemap_index.xml");
    }

    @Test
    void noRobotsFileAllowsEverythingAndAnUnreadableOneAllowsNothing() {
        assertThat(RobotsRules.allowAll().allows("/anything")).isTrue();
        assertThat(RobotsRules.denyAll().allows("/anything")).isFalse();
        assertThat(RobotsRules.parse("User-agent: *\nDisallow:\n", "pricepulse").allows("/x")).isTrue();
    }
}
