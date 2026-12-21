package com.costcomargin.hunter.engine

import kotlin.math.roundToInt

/**
 * 신선식품(고기·생선 등) 제외 및 부피/무게 초과 상품 제외 필터 엔진 (backend/filters.py 1:1 이식).
 */
object EligibilityFilter {

    private val NON_FOOD_CATEGORIES = setOf(
        "뷰티", "화장품", "스킨케어", "바디케어", "헤어케어", "향수",
        "건강기능식품", "영양제", "비타민",
        "소형가전", "가전", "디지털", "전자제품",
        "패션", "의류", "잡화", "신발",
        "주방", "생활용품", "주방/생활", "완구", "문구", "아웃도어",
    )

    private val PERISHABLE_FALSE_POSITIVE_PHRASES = listOf(
        "모이스처라이징 크림", "수분크림", "핸드크림", "아이크림", "선크림", "썬크림",
        "바디크림", "페이셜 크림", "리페어 크림", "장벽 크림", "세타필 크림", "에스트라 크림",
        "아토베리어", "바디로션", "바디워시", "바디버터", "립버터", "립밤",
        "밀크씨슬", "밀크시슬", "바디밀크", "클렌징밀크", "연어 pdrn", "pdrn",
        "오메가3", "알티지 오메가", "피쉬오일", "크릴오일",
        "아보카도 오일", "아보카도오일", "올리브 오일", "올리브오일", "트러플 오일",
        "땅콩버터", "피넛버터", "아몬드버터", "코코아 버터", "시어버터", "쉐어버터",
        "비타민c", "레몬맛", "오렌지맛", "딸기맛", "복숭아맛", "블루베리맛",
        "애플워치", "애플 에어팟", "애플 아이패드", "애플 맥북", "애플 펜슬",
        "치즈볼", "치즈크래커", "체다치즈 팝콘",
        "육포", "스팸", "런천미트", "참치캔", "동원참치", "사조참치",
        "카레", "레토르트", "컵라면", "라면", "파스타 소스", "토마토 소스", "토마토 페이스트",
        "케첩", "잼", "마누카꿀", "꿀", "건과일", "건망고", "건크랜베리", "동결건조",
        "견과류", "아몬드", "호두", "캐슈넛", "피스타치오",
        "쿠키", "비스킷", "초콜릿", "젤리", "사탕",
        "커피", "원두", "캡슐커피", "녹차", "홍차", "티백",
        "프로틴 파우더", "단백질 쉐이크",
    )

    private val PERISHABLE_CATEGORIES = listOf(
        "정육", "축산", "육류", "수산", "해산물", "어패류", "청과", "과일", "채소", "농산",
        "신선식품", "신선", "냉장", "냉동", "유제품", "베이커리", "제과제빵", "델리",
        "즉석조리", "반찬", "김치", "계란", "두부",
        "fresh", "meat", "seafood", "produce", "bakery", "deli", "chilled", "frozen",
    )

    private val PERISHABLE_KEYWORD_GROUPS: List<Pair<String, List<String>>> = listOf(
        "정육/육류" to listOf(
            "소고기", "쇠고기", "한우", "와규", "돼지고기", "삼겹살", "목살", "오겹살",
            "항정살", "가브리살", "갈비살", "la갈비", "소갈비", "돼지갈비", "척아이롤",
            "등심", "안심", "채끝", "부채살", "살치살", "차돌박이", "우삼겹",
            "스테이크용", "불고기용", "양념불고기", "닭고기", "생닭", "닭봉", "닭다리",
            "닭가슴살", "훈제오리", "오리고기", "양고기", "양갈비", "족발", "보쌈",
            "베이컨", "생햄", "하몽", "소시지", "미트볼", "떡갈비", "돈까스", "탕수육",
        ),
        "수산/생선/해산물" to listOf(
            "생선", "생연어", "훈제연어", "연어회", "연어 필렛", "연어필렛", "노르웨이 연어",
            "고등어", "갈치", "조기", "광어", "우럭", "방어", "참치회", "초밥", "스시",
            "사시미", "모둠회", "물회", "생새우", "흰다리새우", "칵테일새우", "블랙타이거",
            "새우살", "랍스터", "킹크랩", "대게", "꽃게", "전복", "생굴", "석화", "홍합",
            "바지락", "조개", "가리비", "오징어", "문어", "낙지", "주꾸미", "명란",
            "알탕", "어묵탕", "장어", "해물모둠", "크랩",
        ),
        "청과/채소/농산" to listOf(
            "생딸기", "딸기 ", "설향 딸기", "샤인머스캣", "청포도", "적포도", "블루베리",
            "생체리", "미국산 체리", "생아보카도", "바나나", "오렌지 ", "네이블 오렌지",
            "생망고", "골드키위", "그린키위", "방울토마토", "대추토마토", "생토마토",
            "양파", "감자", "고구마", "샐러드", "양상추", "로메인", "시금치", "브로콜리",
            "파프리카", "버섯", "표고버섯", "팽이버섯", "새송이", "깐마늘", "대파", "배추",
            "애호박", "오이", "당근", "수박", "멜론", "복숭아", "자두", "사과 ", "부사 사과", "신고배",
        ),
        "유제품/계란/냉장" to listOf(
            "우유", "멸균우유", "요거트", "요구르트", "그릭요거트", "모짜렐라", "크림치즈",
            "스트링치즈", "체다치즈", "부라타", "브리치즈", "슬라이스 치즈",
            "가염버터", "무염버터", "이즈니 버터", "앵커 버터", "생크림", "휘핑크림",
            "계란", "달걀", "유정란", "구운란", "두부", "순두부", "콩나물", "숙주",
        ),
        "베이커리/델리/즉석식품" to listOf(
            "케이크", "치즈케이크", "티라미수", "타르트", "크루아상", "머핀", "베이글",
            "디너롤", "모닝빵", "식빵", "바게트", "도넛", "단팥빵", "로티세리", "통닭",
            "불고기베이크", "치킨베이크", "핫도그", "콤비네이션 피자", "페퍼로니 피자",
            "치즈피자", "하이롤러", "샌드위치", "포케", "김밥", "유부초밥", "밀키트",
            "부대찌개", "감자탕", "곱창전골", "생면", "냉면", "칼국수", "떡볶이",
            "절편", "인절미", "송편", "백설기", "김치", "포기김치", "열무김치", "젓갈", "게장", "반찬",
        ),
        "냉장/냉동/신선표기" to listOf(
            "(냉장)", "[냉장]", "냉장 ", "냉장보관",
            "(냉동)", "[냉동]", "냉동 ", "냉동보관",
            "아이스크림", "하겐다즈", "만두", "교자", "냉동피자", "감자튀김",
            "치킨너겟", "핫윙", "신선배송", "새벽배송", "활어", "생물",
        ),
    )

    private val BULKY_CATEGORIES = listOf(
        "가구", "침대", "매트리스", "대형가전", "tv", "냉장고", "세탁기", "건조기",
        "타이어", "자동차타이어", "대형캠핑", "야외가구", "헬스기구", "안마의자",
        "furniture", "major appliance", "tire",
    )

    private val BULKY_KEYWORD_GROUPS: List<Pair<String, List<String>>> = listOf(
        "가구/매트리스" to listOf(
            "소파", "리클라이너", "침대", "매트리스", "토퍼", "식탁", "책상", "컴퓨터책상",
            "옷장", "서랍장", "책장", "신발장", "거실장", "화장대", "철제 선반", "철제선반",
            "5단 선반", "6단 선반", "스틸랙", "중량랙", "창고선반", "행거", "안마의자",
            "마사지체어", "게이밍 의자", "사무용 의자", "식탁의자", "금고", "대형금고",
        ),
        "대형가전" to listOf(
            "냉장고", "김치냉장고", "와인셀러", "세탁기", "건조기", "워시타워", "스타일러",
            "에어드레서", "에어컨", "식기세척기", "빌트인",
            "인덕션 2구", "인덕션 3구", "인덕션 4구", "인덕션 레인지", "인덕션레인지",
            "가스레인지", "전기레인지", "하이라이트",
            "qled tv", "oled tv", "uhd tv", "스마트 tv", "스마트tv", "텔레비전",
            "스탠바이미", "광파오븐", "대형오븐", "제빙기", "타워형 공기청정기", "냉온풍기",
            "의류관리기", "로봇청소기 스테이션", "스틱청소기", "무선 청소기", "무선청소기",
            "진공청소기", "물걸레청소기", "전자레인지", "제습기", "온수매트", "전기매트",
            "카본매트", "선풍기", "서큘레이터", "히터", "온풍기",
        ),
        "대형스포츠/캠핑/유아/차량" to listOf(
            "타이어", "자동차 배터리", "사다리", "발전기", "러닝머신", "트레드밀",
            "실내자전거", "스핀바이크", "로잉머신", "자전거", "전동킥보드", "전기자전거",
            "유모차", "카시트", "바운서", "대형텐트", "리빙쉘", "캐노피", "파빌리온",
            "가제보", "천막", "바베큐 그릴", "바베큐그릴", "대형 아이스박스",
            "쿨러 50l", "쿨러 60l", "쿨러 70l", "카약", "패들보드", "골프백", "캐디백",
            "28인치 캐리어", "29인치 캐리어", "30인치 캐리어", "32인치 캐리어",
        ),
        "부피큰 제지/생필품/대용량중량물" to listOf(
            "두루마리", "롤화장지", "롤 화장지", "화장지 30롤", "화장지 36롤",
            "바스 티슈", "바스티슈", "키친타월 12롤", "키친타올 12롤", "키친타월 15롤",
            "페이퍼타월", "생수", "미네랄워터", "스파클링워터 24", "탄산수 24", "탄산수 30",
            "백미 10kg", "백미 20kg", "쌀 10kg", "쌀 20kg",
            "고양이 모래", "고양이모래", "벤토나이트", "애견사료 10kg", "애견사료 15kg",
            "강아지 사료 15kg", "강아지사료 18kg", "대형 기저귀", "기저귀 박스", "물티슈 20팩",
        ),
    )

    private val COSTCO_URL_PERISHABLE_SEGMENTS = listOf(
        "/fresh", "/meat", "/seafood", "/produce", "/bakery", "/deli",
        "/chilled", "/frozen", "/dairy", "/eggs", "/fruits", "/vegetables",
        "/kimchi", "/refrigerated",
    )

    private val COSTCO_URL_BULKY_SEGMENTS = listOf(
        "/furniture", "/mattresses", "/tires", "/refrigerators", "/washers", "/dryers",
        "/dishwashers", "/electric-ranges", "/gas-stoves", "/tvs", "/televisions",
        "/air-conditioners", "/massage-chairs", "/patio", "/outdoor-living", "/sheds",
        "/exercise-equipment", "/bicycles", "/strollers", "/car-seats", "/vacuums",
        "/luggage-sets", "/bath-tissue", "/paper-towels", "/bottled-water",
        "/pet-food", "/cat-litter", "/rice",
    )

    private val KG_REGEX = Regex("""(\d+(?:\.\d+)?)\s*kg\s*(?:[x×*]\s*(\d+))?""")
    private val G_REGEX = Regex("""(\d+(?:\.\d+)?)\s*g(?![a-z])\s*(?:[x×*]\s*(\d+))?""")
    private val LITER_REGEX = Regex("""(\d+(?:\.\d+)?)\s*(?:l|ℓ|리터)(?![a-z])\s*(?:[x×*]\s*(\d+))?""")
    private val ML_REGEX = Regex("""(\d+(?:\.\d+)?)\s*ml\s*(?:[x×*]\s*(\d+))?""")
    private val DIM3_REGEX = Regex("""(\d+(?:\.\d+)?)\s*[x×*]\s*(\d+(?:\.\d+)?)\s*[x×*]\s*(\d+(?:\.\d+)?)\s*(cm|mm)""")
    private val METER_REGEX = Regex("""(?:높이|길이|전고|폭|크기)?\s*(\d+(?:\.\d+)?)\s*(?:m|미터)(?![a-z])""")
    private val INCH_REGEX = Regex("""(\d{2,3})\s*(?:인치|형|inch|")""")
    private val ROLL_REGEX = Regex("""(\d+)\s*롤""")

    fun parsePhysicalSpecs(
        text: String,
        explicitWeightKg: Double? = null,
        explicitDimSumCm: Double? = null,
    ): PhysicalSpecs {
        val lower = text.lowercase().replace(",", "")
        var weightKg = explicitWeightKg
        var liquidLiters: Double? = null
        var dimSumCm = explicitDimSumCm
        var screenInches: Double? = null
        var rollCount: Int? = null

        if (weightKg == null) {
            val weights = mutableListOf<Double>()
            for (m in KG_REGEX.findAll(lower)) {
                val valKg = m.groupValues[1].toDoubleOrNull() ?: continue
                val mult = m.groupValues[2].toIntOrNull() ?: 1
                weights.add(((valKg * mult) * 1000.0).roundToInt() / 1000.0)
            }
            for (m in G_REGEX.findAll(lower)) {
                val valG = (m.groupValues[1].toDoubleOrNull() ?: continue) / 1000.0
                val mult = m.groupValues[2].toIntOrNull() ?: 1
                weights.add(((valG * mult) * 1000.0).roundToInt() / 1000.0)
            }
            if (weights.isNotEmpty()) {
                weightKg = weights.max()
            }
        }

        val litersList = mutableListOf<Double>()
        for (m in LITER_REGEX.findAll(lower)) {
            val valL = m.groupValues[1].toDoubleOrNull() ?: continue
            val mult = m.groupValues[2].toIntOrNull() ?: 1
            litersList.add(((valL * mult) * 1000.0).roundToInt() / 1000.0)
        }
        for (m in ML_REGEX.findAll(lower)) {
            val valL = (m.groupValues[1].toDoubleOrNull() ?: continue) / 1000.0
            val mult = m.groupValues[2].toIntOrNull() ?: 1
            litersList.add(((valL * mult) * 1000.0).roundToInt() / 1000.0)
        }
        if (litersList.isNotEmpty()) {
            liquidLiters = litersList.max()
            if (weightKg == null || liquidLiters > weightKg) {
                weightKg = (liquidLiters * 100.0).roundToInt() / 100.0
            }
        }

        if (dimSumCm == null) {
            val mCm = DIM3_REGEX.find(lower)
            if (mCm != null) {
                val a = mCm.groupValues[1].toDouble()
                val b = mCm.groupValues[2].toDouble()
                val c = mCm.groupValues[3].toDouble()
                val div = if (mCm.groupValues[4] == "mm") 10.0 else 1.0
                dimSumCm = (((a + b + c) / div) * 10.0).roundToInt() / 10.0
            } else {
                val cableOrRoll = listOf(
                    "케이블", "충전선", "멀티탭", "호일", "쿠킹호일", "랩 ", "테이프", "치실", "리본", "롤",
                ).any { it in lower }
                if (!cableOrRoll) {
                    val mMeter = METER_REGEX.find(lower)
                    val mVal = mMeter?.groupValues?.get(1)?.toDoubleOrNull()
                    if (mVal != null && mVal in 1.1..4.5) {
                        dimSumCm = ((mVal * 100.0 + 30.0) * 10.0).roundToInt() / 10.0
                    }
                }
            }
        }

        val mInch = INCH_REGEX.find(lower)
        val inchVal = mInch?.groupValues?.get(1)?.toDoubleOrNull()
        if (inchVal != null && inchVal in 15.0..120.0) {
            screenInches = inchVal
        }

        val mRoll = ROLL_REGEX.find(lower)
        if (mRoll != null) {
            rollCount = mRoll.groupValues[1].toIntOrNull()
        }

        return PhysicalSpecs(
            weightKg = weightKg,
            liquidLiters = liquidLiters,
            dimensionSumCm = dimSumCm,
            screenInches = screenInches,
            rollCount = rollCount,
        )
    }

    private fun isNonFoodContext(category: String, nameLower: String): Boolean {
        val catLower = category.lowercase()
        if (NON_FOOD_CATEGORIES.any { it in catLower }) return true
        val hints = listOf(
            "앰플", "세럼", "로션", "토너", "에센스", "샴푸", "트리트먼트", "바디워시",
            "선스틱", "멀티밤", "영양제", "캡슐", "유산균", "비타민",
            "에어팟", "아이패드", "워치", "텀블러", "면도기", "칫솔", "드라이어", "에어랩",
        )
        return hints.any { it in nameLower }
    }

    private fun stripFalsePositives(textLower: String): String {
        var cleaned = textLower
        for (phrase in PERISHABLE_FALSE_POSITIVE_PHRASES) {
            cleaned = cleaned.replace(phrase, " ")
        }
        return cleaned
    }

    fun evaluateProductEligibility(
        name: String,
        category: String = "",
        subcategory: String = "",
        storageType: String = "ambient",
        weightKg: Double? = null,
        dimensionSumCm: Double? = null,
        description: String = "",
        costcoUrl: String = "",
        isTire: Boolean = false,
        settings: AppSettings = AppSettings(),
    ): FilterDecision {
        val fullText = listOf(name, category, subcategory, description).filter { it.isNotBlank() }.joinToString(" ")
        val nameLower = name.lowercase()
        val catLower = "$category $subcategory".lowercase()
        val urlLower = costcoUrl.lowercase()
        val specs = parsePhysicalSpecs(fullText, weightKg, dimensionSumCm)

        // 0) 사용자 커스텀 제외 키워드
        val customRaw = settings.customExcludeKeywords.trim()
        if (customRaw.isNotEmpty()) {
            for (kw in customRaw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }) {
                if (kw in fullText.lowercase()) {
                    return FilterDecision(false, "excluded", "CUSTOM", "사용자 제외 키워드 일치: '$kw'", specs)
                }
            }
        }

        // 0-1) 코스트코 URL 경로 및 타이어 플래그 체크
        if (isTire) {
            return FilterDecision(false, "excluded", "BULKY", "부피/운반불가 제외 (자동차 타이어)", specs)
        }
        for (seg in COSTCO_URL_PERISHABLE_SEGMENTS) {
            if (seg in urlLower) {
                return FilterDecision(false, "excluded", "PERISHABLE", "신선/냉장·냉동 카테고리 제외 (코스트코 분류: ${seg.trim('/')})", specs)
            }
        }
        for (seg in COSTCO_URL_BULKY_SEGMENTS) {
            if (seg in urlLower) {
                return FilterDecision(false, "excluded", "BULKY", "부피/대형 카테고리 제외 (코스트코 분류: ${seg.trim('/')})", specs)
            }
        }

        // 1) 신선/냉장/냉동 차단
        val storageLower = storageType.ifBlank { "ambient" }.lowercase()
        if (storageLower in setOf("chilled", "frozen", "fresh", "refrigerated")) {
            val label = mapOf("chilled" to "냉장", "frozen" to "냉동", "fresh" to "신선", "refrigerated" to "냉장")[storageLower] ?: storageLower
            return FilterDecision(false, "excluded", "PERISHABLE", "신선/온도민감 상품 제외 (보관구분: $label)", specs)
        }

        for (pCat in PERISHABLE_CATEGORIES) {
            if (pCat in catLower) {
                return FilterDecision(false, "excluded", "PERISHABLE", "신선식품 카테고리 제외 ($pCat)", specs)
            }
        }

        val sanitizedName = stripFalsePositives(nameLower)
        val nonFood = isNonFoodContext(category, nameLower)
        for ((groupName, keywords) in PERISHABLE_KEYWORD_GROUPS) {
            if (nonFood && groupName in setOf("청과/채소/농산", "유제품/계란/냉장", "베이커리/델리/즉석식품")) {
                continue
            }
            for (kw in keywords) {
                if (kw in sanitizedName) {
                    return FilterDecision(false, "excluded", "PERISHABLE", "신선식품 제외 ($groupName: ${kw.trim()})", specs)
                }
            }
        }

        // 2) 부피/무게 초과 차단
        for (bCat in BULKY_CATEGORIES) {
            if (bCat in catLower) {
                return FilterDecision(false, "excluded", "BULKY", "부피/대형 카테고리 제외 ($bCat)", specs)
            }
        }
        for ((groupName, keywords) in BULKY_KEYWORD_GROUPS) {
            for (kw in keywords) {
                if (kw in nameLower) {
                    return FilterDecision(false, "excluded", "BULKY", "부피/운반불가 제외 ($groupName: ${kw.trim()})", specs)
                }
            }
        }

        // 3) 물리 수치 기반 판정
        val mode = settings.sizeFilterMode.ifBlank { settings.tradeMode }.lowercase()
        val isParcel = mode == "parcel"
        val maxWeight = if (isParcel) settings.maxWeightKgParcel else settings.maxWeightKgDirect
        val maxDimSum = if (isParcel) settings.maxDimensionSumCmParcel else settings.maxDimensionSumCmDirect
        val maxLiters = if (isParcel) settings.maxLiquidLitersParcel else settings.maxLiquidLitersDirect
        val maxInches = if (isParcel) 27.0 else 32.0
        val modeLabel = if (isParcel) "택배기준" else "직거래 휴대기준"

        if (specs.rollCount != null && specs.rollCount >= 12) {
            return FilterDecision(false, "excluded", "BULKY", "부피초과 제외 (대용량 제지류 ${specs.rollCount}롤)", specs)
        }
        if (specs.screenInches != null && specs.screenInches > maxInches) {
            return FilterDecision(false, "excluded", "BULKY", "부피초과 제외 (${specs.screenInches.toInt()}인치 > $modeLabel ${maxInches.toInt()}인치)", specs)
        }
        if (specs.dimensionSumCm != null && specs.dimensionSumCm > maxDimSum) {
            return FilterDecision(false, "excluded", "BULKY", "부피초과 제외 (세 변 합 ${specs.dimensionSumCm.toInt()}cm > $modeLabel ${maxDimSum.toInt()}cm)", specs)
        }
        if (specs.liquidLiters != null && specs.liquidLiters > maxLiters) {
            return FilterDecision(false, "excluded", "BULKY", "액체 대용량 제외 (${"%.1f".format(specs.liquidLiters)}L > $modeLabel ${"%.1f".format(maxLiters)}L)", specs)
        }
        if (specs.weightKg != null && specs.weightKg > maxWeight) {
            return FilterDecision(false, "excluded", "BULKY", "중량초과 제외 (${"%.1f".format(specs.weightKg)}kg > $modeLabel ${"%.1f".format(maxWeight)}kg)", specs)
        }

        return FilterDecision(true, "allowed", "OK", "통과 (상온/휴대·전달 가능 규격)", specs)
    }
}
