package com.costcomargin.hunter

import com.costcomargin.hunter.engine.AppSettings
import com.costcomargin.hunter.engine.ComplianceEngine
import com.costcomargin.hunter.engine.CostcoParser
import com.costcomargin.hunter.engine.DaangnArticle
import com.costcomargin.hunter.engine.DaangnHtmlParser
import com.costcomargin.hunter.engine.DemandEngine
import com.costcomargin.hunter.engine.EligibilityFilter
import com.costcomargin.hunter.engine.MarginEngine
import com.costcomargin.hunter.engine.NaverHtmlParser
import com.costcomargin.hunter.engine.NaverMatcher
import com.costcomargin.hunter.engine.RawCostcoItem
import com.costcomargin.hunter.engine.WeeklyCocoParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreEnginesTest {

    @Test
    fun perishableAndBulkyFilteringWorks() {
        val perish = listOf(
            Triple("미국산 프라임 소고기 척아이롤 2kg", "정육/축산", "chilled"),
            Triple("노르웨이 생연어 필렛 1.5kg", "수산/해산물", "chilled"),
            Triple("비비고 왕교자 만두 (냉동) 1.4kg", "식품", "frozen"),
        )
        for ((name, cat, storage) in perish) {
            val dec = EligibilityFilter.evaluateProductEligibility(name = name, category = cat, storageType = storage)
            assertFalse("신선식품 통과됨: $name", dec.allowed)
            assertEquals("PERISHABLE", dec.categoryCode)
        }

        val falsePositives = listOf(
            "세타필 모이스처라이징 크림 550g x 2개" to "뷰티/화장품",
            "리쥬란 힐러 연어 PDRN 앰플 30ml x 2개" to "뷰티/화장품",
            "초즌푸드 100% 아보카도 오일 1L" to "상온식품/커피",
            "테팔 인덕션 티타늄 프라이팬 28cm" to "주방/생활",
        )
        for ((name, cat) in falsePositives) {
            val dec = EligibilityFilter.evaluateProductEligibility(name = name, category = cat)
            assertTrue("오탐 제외됨: $name (${dec.reason})", dec.allowed)
        }

        val bulky = listOf(
            "삼성 65인치 QLED 4K 스마트 TV" to "대형가전",
            "커클랜드 바스 티슈 두루마리 화장지 30롤" to "주방/생활",
            "크리스마스 1.8M 장식 트리" to "기타",
            "커클랜드 생수 2L x 12병" to "식품",
        )
        for ((name, cat) in bulky) {
            val dec = EligibilityFilter.evaluateProductEligibility(name = name, category = cat)
            assertFalse("부피초과 통과됨: $name", dec.allowed)
            assertEquals("BULKY", dec.categoryCode)
        }
    }

    @Test
    fun legalComplianceWarningsWork() {
        assertEquals("PROHIBITED", ComplianceEngine.evaluateLegalCompliance("타이레놀 500mg 일반의약품").level)
        assertEquals("PROHIBITED", ComplianceEngine.evaluateLegalCompliance("모엣샹동 임페리얼 브뤼 샴페인 750ml").level)
        assertTrue(ComplianceEngine.evaluateLegalCompliance("리델 레드와인 잔 4개입").level != "PROHIBITED")
        assertTrue(ComplianceEngine.evaluateLegalCompliance("스카치브라이트 수세미 10개").level != "PROHIBITED")

        val hff = ComplianceEngine.evaluateLegalCompliance("오쏘몰 이뮨 멀티비타민 30일분", "건강기능식품")
        assertEquals("CAUTION", hff.level)
        assertTrue("건강기능식품" in hff.law)
    }

    @Test
    fun naverHtmlParsingAndDemandMetricsWork() {
        val html = """
            {"nvMid":"12345","productName":"오쏘몰 이뮨 멀티비타민 30개입",
            "discountedSalePrice":74900,"salePrice":80000,"mallName":"공식몰",
            "purchaseCount":37145,"totalReviewCount":102091,"averageReviewScore":4.9,
            "isOverseaProduct":false,"shoppingExtraInfo":{"deliveryPrice":74900,"keepCount":8377},
            "productUrl":{"pcUrl":"https://smartstore.naver.com/test/1"}}
        """.trimIndent()
        val parsed = NaverHtmlParser.parseNaverSearchHtml(html, excludeOversea = true)
        assertEquals(1, parsed.size)
        assertEquals(74900, parsed[0].lprice)
        assertEquals(37145, parsed[0].purchaseCount)
        assertEquals(102091, parsed[0].reviewCount)
        assertEquals(8377, parsed[0].keepCount)

        val matched = NaverMatcher.matchBestNaverPrices(
            costcoName = "오쏘몰 이뮨 멀티비타민 30개입",
            costcoBrand = "오쏘몰",
            costcoPrice = 72900,
            candidates = parsed,
        )
        assertTrue(matched.matched)
        assertEquals(37145, matched.naverPurchaseCount)

        val liq = DemandEngine.computeLiquidityMetrics(
            naverPurchaseCount = matched.naverPurchaseCount,
            naverReviewCount = matched.naverReviewCount,
            naverKeepCount = matched.naverKeepCount,
            naverSellerCount = matched.naverSellerCount,
            daangnTotalListings = 22,
            daangnRecent14dCount = 12,
            daangnNewListingCount = 5,
        )
        assertEquals(100, liq.naverDemandScore)
        assertTrue(liq.daangnDemandScore >= 90)
        assertTrue(liq.liquidityScore >= 90)
        assertTrue("초고속" in liq.liquidityLabel)
    }

    @Test
    fun daangnStrictMatchingAndTrapBlockingWork() {
        val html = """
            <script>
            window.__remixContext = {"state":{"loaderData":{"routes/_buy-sell-shell":{"buySellArticles":[
              {"id":"1","title":"오쏘몰 이뮨 멀티비타민 30개입 미개봉 새상품","price":"76000","status":"Ongoing","region":{"name":"방배동"},"content":"미개봉 새상품","createdAt":"2099-01-01T00:00:00Z","href":"/kr/buy-sell/1/"},
              {"id":"2","title":"오쏘몰 이뮨 멀티비타민 30개입 개봉 3병먹음","price":"40000","status":"Ongoing","region":{"name":"역삼동"},"content":"개봉함","createdAt":"2099-01-01T00:00:00Z","href":"/kr/buy-sell/2/"},
              {"id":"3","title":"오쏘몰 이뮨 멀티비타민 30개입 코스트코 구매","price":"55000","status":"Ongoing","region":{"name":"서초동"},"content":"상태좋음","createdAt":"2099-01-01T00:00:00Z","href":"/kr/buy-sell/3/"}
            ]}}}};
            </script>
        """.trimIndent()
        val arts = DaangnHtmlParser.parseDaangnSearchHtml(html)
        assertEquals(3, arts.size)

        val dRes = DaangnHtmlParser.matchDaangnMarketPrices(
            costcoName = "오쏘몰 이뮨 멀티비타민 미네랄 30개입",
            costcoBrand = "오쏘몰",
            costcoPrice = 72000,
            articles = arts,
        )
        assertTrue(dRes.found)
        assertEquals(1, dRes.daangnListingCount)
        assertEquals(2, dRes.daangnExcludedUsedCount)
        assertEquals(76000, dRes.daangnMinPrice)

        // 침구 사이즈 / 의류 품목 / 묶음 / 낱개 / 브랜드 오매칭 차단
        val badSize = DaangnHtmlParser.matchDaangnMarketPrices(
            "호텔그랜드 화이트 다운 이불- 싱글", "호텔그랜드", 94990,
            listOf(DaangnArticle("q1", "호텔그랜드 화이트 다운 이불 퀸 새상품", 150000, content = "미개봉")),
        )
        assertFalse(badSize.found)

        val badType = DaangnHtmlParser.matchDaangnMarketPrices(
            "코데즈컴바인 여성 와이드 팬츠", "코데즈컴바인", 17990,
            listOf(DaangnArticle("t1", "코데즈컴바인 여성 코듀로이 후드 집업 새상품", 23000, content = "미개봉")),
        )
        assertFalse(badType.found)

        val badBundle = DaangnHtmlParser.matchDaangnMarketPrices(
            "그레인온 카무트 브랜드밀 효소 3g x 60포", "그레인온", 21590,
            listOf(DaangnArticle("b1", "그레인온 카무트 효소 6박스 미개봉 새상품", 53800, content = "미개봉")),
        )
        assertFalse(badBundle.found)

        val badSingle = DaangnHtmlParser.matchDaangnMarketPrices(
            "헤라 선메이트 프로텍터 50ml x 2", "헤라", 31990,
            listOf(DaangnArticle("s1", "헤라 선메이트 프로텍터 50ml 1개 단품 미개봉 새상품", 24000, content = "미개봉")),
        )
        assertFalse(badSingle.found)

        // 당근 최저 <= 매장가 함정 차단 + 매장추정 없음 검증
        val mTrap = MarginEngine.calculateMargin(
            costcoOnlinePrice = 99990,
            costcoOfflinePrice = 94990,
            naverLowestPrice = 112140,
            daangnMinPrice = 80000,
            daangnMedianPrice = 129000,
            daangnListingCount = 10,
            settings = AppSettings(),
        )
        assertEquals(80000, mTrap.expectedSalePrice)
        assertTrue(mTrap.netProfit < 0)

        val mEq = MarginEngine.calculateMargin(
            costcoOnlinePrice = 25990,
            costcoOfflinePrice = 25990,
            naverLowestPrice = 33000,
            daangnMinPrice = 25990,
            daangnMedianPrice = 32000,
            daangnListingCount = 3,
            settings = AppSettings(),
        )
        assertTrue(mEq.netProfit <= 0)

        val mNoEst = MarginEngine.calculateMargin(
            costcoOnlinePrice = 50000,
            naverLowestPrice = 60000,
            costcoOfflinePrice = null,
            settings = AppSettings(pricingBasis = "naver_ratio"),
        )
        assertEquals(50000, mNoEst.effectiveCostcoPrice)
        assertEquals("online", mNoEst.priceBasis)
    }

    @Test
    fun weeklyCocoAndBulkParsersWork() {
        val fakeRsc = """self.__next_f.push([1,"[{\"id\":\"abc-1\",\"name\":\"그레인온 카무트 효소\",\"product_code\":\"670174\",\"last_price\":21590,\"original_price\":26990,\"discount_price\":5400,\"source_type\":\"store\",\"is_online_only\":false}]"])"""
        val sMap = WeeklyCocoParser.parseWeeklyCocoHtml(fakeRsc)
        assertTrue("670174" in sMap)
        val enriched = WeeklyCocoParser.enrichItemWithOfflinePrice(
            RawCostcoItem(costcoCode = "COSTCO-670174", name = "그레인온 카무트", costcoPrice = 23590),
            sMap,
        )
        assertEquals(21590, enriched.costcoOfflinePrice)
        assertEquals("weeklycoco_store", enriched.offlinePriceSource)

        val skipped = WeeklyCocoParser.enrichItemWithOfflinePrice(
            RawCostcoItem(costcoCode = "COSTCO-670174", name = "그레인온 카무트", costcoPrice = 19000),
            sMap,
        )
        assertNull(skipped.costcoOfflinePrice)

        val bulk = CostcoParser.parseBulkCostcoText(
            """
            상품명, 가격, 카테고리
            브리타 필터 6개입, 34,900원, 주방/생활
            센트룸 멀티구미 160정 27,900원
            삼성 65인치 QLED TV 1,199,000원
            """.trimIndent()
        )
        assertEquals(3, bulk.size)
        assertEquals(34900, bulk[0].costcoPrice)
        assertEquals(27900, bulk[1].costcoPrice)
        assertEquals(1199000, bulk[2].costcoPrice)

        val def = AppSettings()
        assertTrue(def.onlyVerifiedStore)
        assertTrue(def.onlyDaangnVerified)
        assertEquals(40, def.minLiquidityScore)
        assertEquals("", def.serverUrl)
    }
}
