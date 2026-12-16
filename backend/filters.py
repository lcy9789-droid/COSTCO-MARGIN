"""신선식품(고기·생선 등) 제외 및 부피/무게 초과 상품 제외 필터 엔진."""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Any

# 비식품(화장품/영양제/가전/패션/생활) 카테고리 식별자 - 식품 키워드 오탐 방지용
NON_FOOD_CATEGORIES = {
    "뷰티",
    "화장품",
    "스킨케어",
    "바디케어",
    "헤어케어",
    "향수",
    "건강기능식품",
    "영양제",
    "비타민",
    "소형가전",
    "가전",
    "디지털",
    "전자제품",
    "패션",
    "의류",
    "잡화",
    "신발",
    "주방",
    "생활용품",
    "주방/생활",
    "완구",
    "문구",
    "아웃도어",
}

# 비식품에서 자주 쓰이지만 식품 키워드와 겹치는 안전한 표현들
PERISHABLE_FALSE_POSITIVE_PHRASES = (
    "모이스처라이징 크림",
    "수분크림",
    "핸드크림",
    "아이크림",
    "선크림",
    "썬크림",
    "바디크림",
    "페이셜 크림",
    "리페어 크림",
    "장벽 크림",
    "세타필 크림",
    "에스트라 크림",
    "아토베리어",
    "바디로션",
    "바디워시",
    "바디버터",
    "립버터",
    "립밤",
    "밀크씨슬",
    "밀크시슬",
    "바디밀크",
    "클렌징밀크",
    "연어 pdrn",
    "pdrn",
    "오메가3",
    "알티지 오메가",
    "피쉬오일",
    "크릴오일",
    "아보카도 오일",
    "아보카도오일",
    "올리브 오일",
    "올리브오일",
    "트러플 오일",
    "땅콩버터",
    "피넛버터",
    "아몬드버터",
    "코코아 버터",
    "시어버터",
    "쉐어버터",
    "비타민c",
    "레몬맛",
    "오렌지맛",
    "딸기맛",
    "복숭아맛",
    "블루베리맛",
    "애플워치",
    "애플 에어팟",
    "애플 아이패드",
    "애플 맥북",
    "애플 펜슬",
    "치즈볼",
    "치즈크래커",
    "체다치즈 팝콘",
    "육포",
    "스팸",
    "런천미트",
    "참치캔",
    "동원참치",
    "사조참치",
    "카레",
    "레토르트",
    "컵라면",
    "라면",
    "파스타 소스",
    "토마토 소스",
    "토마토 페이스트",
    "케첩",
    "잼",
    "마누카꿀",
    "꿀",
    "건과일",
    "건망고",
    "건크랜베리",
    "동결건조",
    "견과류",
    "아몬드",
    "호두",
    "캐슈넛",
    "피스타치오",
    "쿠키",
    "비스킷",
    "초콜릿",
    "젤리",
    "사탕",
    "커피",
    "원두",
    "캡슐커피",
    "녹차",
    "홍차",
    "티백",
    "프로틴 파우더",
    "단백질 쉐이크",
)

# 1) 신선/냉장/냉동/단기유통기한 차단 카테고리
PERISHABLE_CATEGORIES = (
    "정육",
    "축산",
    "육류",
    "수산",
    "해산물",
    "어패류",
    "청과",
    "과일",
    "채소",
    "농산",
    "신선식품",
    "신선",
    "냉장",
    "냉동",
    "유제품",
    "베이커리",
    "제과제빵",
    "델리",
    "즉석조리",
    "반찬",
    "김치",
    "계란",
    "두부",
    "fresh",
    "meat",
    "seafood",
    "produce",
    "bakery",
    "deli",
    "chilled",
    "frozen",
)

# 2) 신선/냉장/냉동/단기유통기한 차단 키워드 (분류명, 키워드 리스트)
PERISHABLE_KEYWORD_GROUPS: list[tuple[str, tuple[str, ...]]] = [
    (
        "정육/육류",
        (
            "소고기",
            "쇠고기",
            "한우",
            "와규",
            "돼지고기",
            "삼겹살",
            "목살",
            "오겹살",
            "항정살",
            "가브리살",
            "갈비살",
            "la갈비",
            "소갈비",
            "돼지갈비",
            "척아이롤",
            "등심",
            "안심",
            "채끝",
            "부채살",
            "살치살",
            "차돌박이",
            "우삼겹",
            "스테이크용",
            "불고기용",
            "양념불고기",
            "닭고기",
            "생닭",
            "닭봉",
            "닭다리",
            "닭가슴살",
            "훈제오리",
            "오리고기",
            "양고기",
            "양갈비",
            "족발",
            "보쌈",
            "베이컨",
            "생햄",
            "하몽",
            "소시지",
            "미트볼",
            "떡갈비",
            "돈까스",
            "탕수육",
        ),
    ),
    (
        "수산/생선/해산물",
        (
            "생선",
            "생연어",
            "훈제연어",
            "연어회",
            "연어 필렛",
            "연어필렛",
            "노르웨이 연어",
            "고등어",
            "갈치",
            "조기",
            "광어",
            "우럭",
            "방어",
            "참치회",
            "초밥",
            "스시",
            "사시미",
            "모둠회",
            "물회",
            "생새우",
            "흰다리새우",
            "칵테일새우",
            "블랙타이거",
            "새우살",
            "랍스터",
            "킹크랩",
            "대게",
            "꽃게",
            "전복",
            "생굴",
            "석화",
            "홍합",
            "바지락",
            "조개",
            "가리비",
            "오징어",
            "문어",
            "낙지",
            "주꾸미",
            "명란",
            "알탕",
            "어묵탕",
            "장어",
            "해물모둠",
            "크랩",
        ),
    ),
    (
        "청과/채소/농산",
        (
            "생딸기",
            "딸기 ",
            "설향 딸기",
            "샤인머스캣",
            "청포도",
            "적포도",
            "블루베리",
            "생체리",
            "미국산 체리",
            "생아보카도",
            "바나나",
            "오렌지 ",
            "네이블 오렌지",
            "생망고",
            "골드키위",
            "그린키위",
            "방울토마토",
            "대추토마토",
            "생토마토",
            "양파",
            "감자",
            "고구마",
            "샐러드",
            "양상추",
            "로메인",
            "시금치",
            "브로콜리",
            "파프리카",
            "버섯",
            "표고버섯",
            "팽이버섯",
            "새송이",
            "깐마늘",
            "대파",
            "배추",
            "애호박",
            "오이",
            "당근",
            "수박",
            "멜론",
            "복숭아",
            "자두",
            "사과 ",
            "부사 사과",
            "신고배",
        ),
    ),
    (
        "유제품/계란/냉장",
        (
            "우유",
            "멸균우유",
            "요거트",
            "요구르트",
            "그릭요거트",
            "모짜렐라",
            "크림치즈",
            "스트링치즈",
            "체다치즈",
            "부라타",
            "브리치즈",
            "슬라이스 치즈",
            "가염버터",
            "무염버터",
            "이즈니 버터",
            "앵커 버터",
            "생크림",
            "휘핑크림",
            "계란",
            "달걀",
            "유정란",
            "구운란",
            "두부",
            "순두부",
            "콩나물",
            "숙주",
        ),
    ),
    (
        "베이커리/델리/즉석식품",
        (
            "케이크",
            "치즈케이크",
            "티라미수",
            "타르트",
            "크루아상",
            "머핀",
            "베이글",
            "디너롤",
            "모닝빵",
            "식빵",
            "바게트",
            "도넛",
            "단팥빵",
            "로티세리",
            "통닭",
            "불고기베이크",
            "치킨베이크",
            "핫도그",
            "콤비네이션 피자",
            "페퍼로니 피자",
            "치즈피자",
            "하이롤러",
            "샌드위치",
            "포케",
            "김밥",
            "유부초밥",
            "밀키트",
            "부대찌개",
            "감자탕",
            "곱창전골",
            "생면",
            "냉면",
            "칼국수",
            "떡볶이",
            "절편",
            "인절미",
            "송편",
            "백설기",
            "김치",
            "포기김치",
            "열무김치",
            "젓갈",
            "게장",
            "반찬",
        ),
    ),
    (
        "냉장/냉동/신선표기",
        (
            "(냉장)",
            "[냉장]",
            "냉장 ",
            "냉장보관",
            "(냉동)",
            "[냉동]",
            "냉동 ",
            "냉동보관",
            "아이스크림",
            "하겐다즈",
            "만두",
            "교자",
            "냉동피자",
            "감자튀김",
            "치킨너겟",
            "핫윙",
            "신선배송",
            "새벽배송",
            "활어",
            "생물",
        ),
    ),
]

# 3) 부피/무게 초과 차단 카테고리
BULKY_CATEGORIES = (
    "가구",
    "침대",
    "매트리스",
    "대형가전",
    "tv",
    "냉장고",
    "세탁기",
    "건조기",
    "타이어",
    "자동차타이어",
    "대형캠핑",
    "야외가구",
    "헬스기구",
    "안마의자",
    "furniture",
    "major appliance",
    "tire",
)

# 4) 부피/무게 초과 차단 키워드
BULKY_KEYWORD_GROUPS: list[tuple[str, tuple[str, ...]]] = [
    (
        "가구/매트리스",
        (
            "소파",
            "리클라이너",
            "침대",
            "매트리스",
            "토퍼",
            "식탁",
            "책상",
            "컴퓨터책상",
            "옷장",
            "서랍장",
            "책장",
            "신발장",
            "거실장",
            "화장대",
            "철제 선반",
            "철제선반",
            "5단 선반",
            "6단 선반",
            "스틸랙",
            "중량랙",
            "창고선반",
            "행거",
            "안마의자",
            "마사지체어",
            "게이밍 의자",
            "사무용 의자",
            "식탁의자",
            "금고",
            "대형금고",
        ),
    ),
    (
        "대형가전",
        (
            "냉장고",
            "김치냉장고",
            "와인셀러",
            "세탁기",
            "건조기",
            "워시타워",
            "스타일러",
            "에어드레서",
            "에어컨",
            "식기세척기",
            "빌트인",
            "인덕션 2구",
            "인덕션 3구",
            "인덕션 4구",
            "인덕션 레인지",
            "인덕션레인지",
            "가스레인지",
            "전기레인지",
            "하이라이트",
            "qled tv",
            "oled tv",
            "uhd tv",
            "스마트 tv",
            "스마트tv",
            "텔레비전",
            "스탠바이미",
            "광파오븐",
            "대형오븐",
            "제빙기",
            "타워형 공기청정기",
            "냉온풍기",
            "의류관리기",
            "로봇청소기 스테이션",
            "스틱청소기",
            "무선 청소기",
            "무선청소기",
            "진공청소기",
            "물걸레청소기",
            "전자레인지",
            "제습기",
            "온수매트",
            "전기매트",
            "카본매트",
            "선풍기",
            "서큘레이터",
            "히터",
            "온풍기",
        ),
    ),
    (
        "대형스포츠/캠핑/유아/차량",
        (
            "타이어",
            "자동차 배터리",
            "사다리",
            "발전기",
            "러닝머신",
            "트레드밀",
            "실내자전거",
            "스핀바이크",
            "로잉머신",
            "자전거",
            "전동킥보드",
            "전기자전거",
            "유모차",
            "카시트",
            "바운서",
            "대형텐트",
            "리빙쉘",
            "캐노피",
            "파빌리온",
            "가제보",
            "천막",
            "바베큐 그릴",
            "바베큐그릴",
            "대형 아이스박스",
            "쿨러 50l",
            "쿨러 60l",
            "쿨러 70l",
            "카약",
            "패들보드",
            "골프백",
            "캐디백",
            "28인치 캐리어",
            "29인치 캐리어",
            "30인치 캐리어",
            "32인치 캐리어",
        ),
    ),
    (
        "부피큰 제지/생필품/대용량중량물",
        (
            "두루마리",
            "롤화장지",
            "롤 화장지",
            "화장지 30롤",
            "화장지 36롤",
            "바스 티슈",
            "바스티슈",
            "키친타월 12롤",
            "키친타올 12롤",
            "키친타월 15롤",
            "페이퍼타월",
            "생수",
            "미네랄워터",
            "스파클링워터 24",
            "탄산수 24",
            "탄산수 30",
            "백미 10kg",
            "백미 20kg",
            "쌀 10kg",
            "쌀 20kg",
            "고양이 모래",
            "고양이모래",
            "벤토나이트",
            "애견사료 10kg",
            "애견사료 15kg",
            "강아지 사료 15kg",
            "강아지사료 18kg",
            "대형 기저귀",
            "기저귀 박스",
            "물티슈 20팩",
        ),
    ),
]


@dataclass
class PhysicalSpecs:
    weight_kg: float | None = None
    liquid_liters: float | None = None
    dimension_sum_cm: float | None = None
    screen_inches: float | None = None
    roll_count: int | None = None


@dataclass
class FilterDecision:
    allowed: bool
    status: str  # "allowed" | "excluded"
    category_code: str  # "OK" | "PERISHABLE" | "BULKY" | "CUSTOM"
    reason: str
    specs: PhysicalSpecs

    def to_dict(self) -> dict[str, Any]:
        return {
            "allowed": self.allowed,
            "status": self.status,
            "category_code": self.category_code,
            "reason": self.reason,
            "weight_kg": self.specs.weight_kg,
            "liquid_liters": self.specs.liquid_liters,
            "dimension_sum_cm": self.specs.dimension_sum_cm,
            "screen_inches": self.specs.screen_inches,
            "roll_count": self.specs.roll_count,
        }


def parse_physical_specs(
    text: str,
    explicit_weight_kg: float | None = None,
    explicit_dim_sum_cm: float | None = None,
) -> PhysicalSpecs:
    """상품명/설명에서 무게(kg), 액체용량(L), 세 변 합(cm), 화면크기(인치), 롤 수를 추출."""
    lower = text.lower().replace(",", "")
    specs = PhysicalSpecs(
        weight_kg=explicit_weight_kg,
        dimension_sum_cm=explicit_dim_sum_cm,
    )

    # 1) 무게 추출 (예: 2.5kg x 2, 500g x 12, 10kg)
    if specs.weight_kg is None:
        total_weights: list[float] = []
        # 멀티팩 kg: 2.5kg x 4 또는 2.5kg*4
        for m in re.finditer(r"(\d+(?:\.\d+)?)\s*kg\s*(?:[x×*]\s*(\d+))?", lower):
            val = float(m.group(1))
            mult = int(m.group(2)) if m.group(2) else 1
            total_weights.append(round(val * mult, 3))
        # 멀티팩 g: 500g x 12
        for m in re.finditer(r"(\d+(?:\.\d+)?)\s*g(?!b|hz)\s*(?:[x×*]\s*(\d+))?", lower):
            val = float(m.group(1)) / 1000.0
            mult = int(m.group(2)) if m.group(2) else 1
            total_weights.append(round(val * mult, 3))
        if total_weights:
            specs.weight_kg = max(total_weights)

    # 2) 액체 용량 추출 (예: 2L x 6, 500ml x 24, 3.78L)
    liters_list: list[float] = []
    for m in re.finditer(r"(\d+(?:\.\d+)?)\s*(?:l|ℓ|리터)(?![a-z])\s*(?:[x×*]\s*(\d+))?", lower):
        val = float(m.group(1))
        mult = int(m.group(2)) if m.group(2) else 1
        liters_list.append(round(val * mult, 3))
    for m in re.finditer(r"(\d+(?:\.\d+)?)\s*ml\s*(?:[x×*]\s*(\d+))?", lower):
        val = float(m.group(1)) / 1000.0
        mult = int(m.group(2)) if m.group(2) else 1
        liters_list.append(round(val * mult, 3))
    if liters_list:
        specs.liquid_liters = max(liters_list)
        # 액체 1L ≈ 1kg 추정 (명시 무게가 없을 때 보강)
        if specs.weight_kg is None or specs.liquid_liters > specs.weight_kg:
            specs.weight_kg = round(specs.liquid_liters, 2)

    # 3) 치수 추출 (예: 120 x 60 x 75 cm 또는 1200x600x750mm, 또는 대형 단일 높이 1.5M / 1.8M)
    if specs.dimension_sum_cm is None:
        m_cm = re.search(
            r"(\d+(?:\.\d+)?)\s*[x×*]\s*(\d+(?:\.\d+)?)\s*[x×*]\s*(\d+(?:\.\d+)?)\s*(cm|mm)",
            lower,
        )
        if m_cm:
            a, b, c = float(m_cm.group(1)), float(m_cm.group(2)), float(m_cm.group(3))
            unit = m_cm.group(4)
            divisor = 10.0 if unit == "mm" else 1.0
            specs.dimension_sum_cm = round((a + b + c) / divisor, 1)
        else:
            # 대형 단일 높이/길이 (예: 트리/장식 높이 1.8M, 1.2M) - 케이블/호일/랩 등 길이는 제외
            cable_or_roll = any(
                k in lower for k in ("케이블", "충전선", "멀티탭", "호일", "쿠킹호일", "랩 ", "테이프", "치실", "리본", "롤")
            )
            if not cable_or_roll:
                m_meter = re.search(r"(?:높이|길이|전고|폭|크기)?\s*(\d+(?:\.\d+)?)\s*(?:m|미터)(?![a-z])", lower)
                if m_meter:
                    m_val = float(m_meter.group(1))
                    if 1.1 <= m_val <= 4.5:
                        # 한 변만 1.1m 이상이면 포장 세 변 합은 최소 130cm 이상
                        specs.dimension_sum_cm = round(m_val * 100.0 + 30.0, 1)

    # 4) 화면 크기 / 인치 추출 (TV, 모니터, 대형 캐리어)
    m_inch = re.search(r"(\d{2,3})\s*(?:인치|형|inch|\")", lower)
    if m_inch:
        inch_val = float(m_inch.group(1))
        if 15 <= inch_val <= 120:
            specs.screen_inches = inch_val

    # 5) 화장지/키친타월 롤 수 추출
    m_roll = re.search(r"(\d+)\s*롤", lower)
    if m_roll:
        specs.roll_count = int(m_roll.group(1))

    return specs


def _is_non_food_context(category: str, name_lower: str) -> bool:
    cat_lower = category.lower()
    if any(nf in cat_lower for nf in NON_FOOD_CATEGORIES):
        return True
    non_food_hints = (
        "앰플",
        "세럼",
        "로션",
        "토너",
        "에센스",
        "샴푸",
        "트리트먼트",
        "바디워시",
        "선스틱",
        "멀티밤",
        "영양제",
        "캡슐",
        "유산균",
        "비타민",
        "에어팟",
        "아이패드",
        "워치",
        "텀블러",
        "면도기",
        "칫솔",
        "드라이어",
        "에어랩",
    )
    return any(hint in name_lower for hint in non_food_hints)


def _strip_false_positives(text_lower: str) -> str:
    cleaned = text_lower
    for phrase in PERISHABLE_FALSE_POSITIVE_PHRASES:
        cleaned = cleaned.replace(phrase, " ")
    return cleaned


# 코스트코 URL 경로 기반 신선식품/부피초과 판별 세그먼트
COSTCO_URL_PERISHABLE_SEGMENTS = (
    "/fresh",
    "/meat",
    "/seafood",
    "/produce",
    "/bakery",
    "/deli",
    "/chilled",
    "/frozen",
    "/dairy",
    "/eggs",
    "/fruits",
    "/vegetables",
    "/kimchi",
    "/refrigerated",
)

COSTCO_URL_BULKY_SEGMENTS = (
    "/furniture",
    "/mattresses",
    "/tires",
    "/refrigerators",
    "/washers",
    "/dryers",
    "/dishwashers",
    "/electric-ranges",
    "/gas-stoves",
    "/tvs",
    "/televisions",
    "/air-conditioners",
    "/massage-chairs",
    "/patio",
    "/outdoor-living",
    "/sheds",
    "/exercise-equipment",
    "/bicycles",
    "/strollers",
    "/car-seats",
    "/vacuums",
    "/luggage-sets",
    "/bath-tissue",
    "/paper-towels",
    "/bottled-water",
    "/pet-food",
    "/cat-litter",
    "/rice",
)


def evaluate_product_eligibility(
    name: str,
    category: str = "",
    subcategory: str = "",
    storage_type: str = "ambient",
    weight_kg: float | None = None,
    dimension_sum_cm: float | None = None,
    description: str = "",
    costco_url: str = "",
    is_tire: bool = False,
    settings: dict[str, Any] | None = None,
) -> FilterDecision:
    """코스트코 상품이 C2C(당근/택배) 리셀 대상에 적합한지 판정."""
    cfg = settings or {}
    full_text = f"{name} {category} {subcategory} {description}".strip()
    name_lower = name.lower()
    cat_lower = f"{category} {subcategory}".lower()
    url_lower = (costco_url or "").lower()
    specs = parse_physical_specs(
        full_text,
        explicit_weight_kg=weight_kg,
        explicit_dim_sum_cm=dimension_sum_cm,
    )

    # 0) 사용자 커스텀 제외 키워드
    custom_kw_raw = str(cfg.get("custom_exclude_keywords", "") or "")
    if custom_kw_raw.strip():
        for kw in [k.strip().lower() for k in custom_kw_raw.split(",") if k.strip()]:
            if kw in full_text.lower():
                return FilterDecision(
                    allowed=False,
                    status="excluded",
                    category_code="CUSTOM",
                    reason=f"사용자 제외 키워드 일치: '{kw}'",
                    specs=specs,
                )

    # 0-1) 코스트코 공식 URL 경로 및 타이어 플래그 체크
    if is_tire:
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="BULKY",
            reason="부피/운반불가 제외 (자동차 타이어)",
            specs=specs,
        )
    for seg in COSTCO_URL_PERISHABLE_SEGMENTS:
        if seg in url_lower:
            return FilterDecision(
                allowed=False,
                status="excluded",
                category_code="PERISHABLE",
                reason=f"신선/냉장·냉동 카테고리 제외 (코스트코 분류: {seg.strip('/')})",
                specs=specs,
            )
    for seg in COSTCO_URL_BULKY_SEGMENTS:
        if seg in url_lower:
            return FilterDecision(
                allowed=False,
                status="excluded",
                category_code="BULKY",
                reason=f"부피/대형 카테고리 제외 (코스트코 분류: {seg.strip('/')})",
                specs=specs,
            )

    # 1) 신선/냉장/냉동/단기유통기한 식품 차단
    storage_lower = (storage_type or "ambient").lower()
    if storage_lower in ("chilled", "frozen", "fresh", "refrigerated"):
        label = {"chilled": "냉장", "frozen": "냉동", "fresh": "신선", "refrigerated": "냉장"}.get(
            storage_lower, storage_lower
        )
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="PERISHABLE",
            reason=f"신선/온도민감 상품 제외 (보관구분: {label})",
            specs=specs,
        )

    for p_cat in PERISHABLE_CATEGORIES:
        if p_cat in cat_lower:
            return FilterDecision(
                allowed=False,
                status="excluded",
                category_code="PERISHABLE",
                reason=f"신선식품 카테고리 제외 ({p_cat})",
                specs=specs,
            )

    # 비식품 카테고리가 아닌 경우, 또는 명시적 육류/수산/냉장·냉동 표기가 있는 경우 정밀 키워드 검사
    sanitized_name = _strip_false_positives(name_lower)
    is_non_food = _is_non_food_context(category, name_lower)

    for group_name, keywords in PERISHABLE_KEYWORD_GROUPS:
        # 비식품 문맥일 때는 과일/유제품 오탐 방지를 위해 명시적 냉장/냉동/정육/수산 외 스킵
        if is_non_food and group_name in ("청과/채소/농산", "유제품/계란/냉장", "베이커리/델리/즉석식품"):
            continue
        for kw in keywords:
            if kw in sanitized_name:
                return FilterDecision(
                    allowed=False,
                    status="excluded",
                    category_code="PERISHABLE",
                    reason=f"신선식품 제외 ({group_name}: {kw.strip()})",
                    specs=specs,
                )

    # 2) 부피/무게 초과 상품 차단
    for b_cat in BULKY_CATEGORIES:
        if b_cat in cat_lower:
            return FilterDecision(
                allowed=False,
                status="excluded",
                category_code="BULKY",
                reason=f"부피/대형 카테고리 제외 ({b_cat})",
                specs=specs,
            )

    for group_name, keywords in BULKY_KEYWORD_GROUPS:
        for kw in keywords:
            if kw in name_lower:
                return FilterDecision(
                    allowed=False,
                    status="excluded",
                    category_code="BULKY",
                    reason=f"부피/운반불가 제외 ({group_name}: {kw.strip()})",
                    specs=specs,
                )

    # 3) 물리 수치 기반 부피/무게 판정 (당근 직거래 모드 vs 택배 엄격 모드)
    mode = str(cfg.get("size_filter_mode") or cfg.get("trade_mode") or "direct").lower()
    if mode == "parcel":
        max_weight = float(cfg.get("max_weight_kg_parcel", 5.0))
        max_dim_sum = float(cfg.get("max_dimension_sum_cm_parcel", 100.0))
        max_liters = float(cfg.get("max_liquid_liters_parcel", 3.0))
        max_inches = 27.0
        mode_label = "택배기준"
    else:
        max_weight = float(cfg.get("max_weight_kg_direct", 8.0))
        max_dim_sum = float(cfg.get("max_dimension_sum_cm_direct", 120.0))
        max_liters = float(cfg.get("max_liquid_liters_direct", 4.5))
        max_inches = 32.0
        mode_label = "직거래 휴대기준"

    if specs.roll_count is not None and specs.roll_count >= 12:
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="BULKY",
            reason=f"부피초과 제외 (대용량 제지류 {specs.roll_count}롤)",
            specs=specs,
        )

    if specs.screen_inches is not None and specs.screen_inches > max_inches:
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="BULKY",
            reason=f"부피초과 제외 ({specs.screen_inches:.0f}인치 > {mode_label} {max_inches:.0f}인치)",
            specs=specs,
        )

    if specs.dimension_sum_cm is not None and specs.dimension_sum_cm > max_dim_sum:
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="BULKY",
            reason=f"부피초과 제외 (세 변 합 {specs.dimension_sum_cm:.0f}cm > {mode_label} {max_dim_sum:.0f}cm)",
            specs=specs,
        )

    if specs.liquid_liters is not None and specs.liquid_liters > max_liters:
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="BULKY",
            reason=f"액체 대용량 제외 ({specs.liquid_liters:.1f}L > {mode_label} {max_liters:.1f}L)",
            specs=specs,
        )

    if specs.weight_kg is not None and specs.weight_kg > max_weight:
        return FilterDecision(
            allowed=False,
            status="excluded",
            category_code="BULKY",
            reason=f"중량초과 제외 ({specs.weight_kg:.1f}kg > {mode_label} {max_weight:.1f}kg)",
            specs=specs,
        )

    return FilterDecision(
        allowed=True,
        status="allowed",
        category_code="OK",
        reason="통과 (상온/휴대·전달 가능 규격)",
        specs=specs,
    )
