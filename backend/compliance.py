"""당근마켓 등 C2C 개인간 거래 시 대한민국 법령 위반 소지 품목 판별 및 경고 엔진."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any


@dataclass
class ComplianceCheck:
    level: str  # "NONE" | "CAUTION" | "PROHIBITED"
    badge: str  # UI 짧은 배지 문구
    law: str  # 관련 법령
    message: str  # 상세 안내 문구

    def to_dict(self) -> dict[str, Any]:
        return {
            "legal_warning_level": self.level,
            "legal_warning_badge": self.badge,
            "legal_warning_law": self.law,
            "legal_warning_message": self.message,
        }


# 1) 의약품 (약사법 - 온라인/개인간 거래 전면 금지)
MEDICINE_KEYWORDS = (
    "의약품",
    "일반의약품",
    "전문의약품",
    "타이레놀",
    "이부프로펜",
    "애드빌",
    "아스피린",
    "게보린",
    "탁센",
    "판콜",
    "판피린",
    "감기약",
    "해열제",
    "진통제",
    "소염제",
    "항생제",
    "연고",
    "후시딘",
    "마데카솔",
    "비판텐",
    "파스",
    "케토톱",
    "신신파스",
    "동전파스",
    "소화제",
    "까스활명수",
    "정로환",
    "베아제",
    "변비약",
    "둘코락스",
    "지르텍",
    "클라리틴",
    "알레르기약",
    "무좀약",
    "구충제",
    "멀미약",
    "수면유도제",
    "멜라토닌",
    "점안액",
    "안약",
    "미녹시딜",
    "니코틴패치",
    "니코틴껌",
    "금연보조제",
)

# 2) 주류 (주세법 - 통신판매 및 개인간 재판매 금지)
ALCOHOL_KEYWORDS = (
    "와인",
    "레드와인",
    "화이트와인",
    "스파클링 와인",
    "샴페인",
    "위스키",
    "싱글몰트",
    "버번 위스키",
    "스카치 위스키",
    "스카치위스키",
    "보드카",
    "데킬라",
    "꼬냑",
    "브랜디",
    "리큐르",
    "사케",
    "맥주",
    "라거",
    "에일",
    "소주",
    "막걸리",
    "전통주",
    "하이볼",
    "발베니",
    "맥캘란",
    "글렌피딕",
    "조니워커",
    "모엣샹동",
    "돔페리뇽",
    "커클랜드 보드카",
)
ALCOHOL_URL_SEGMENTS = ("/wine", "/liquor", "/beer", "/alcohol", "/spirits")
ALCOHOL_SAFE_PHRASES = (
    "와인잔",
    "와인 잔",
    "레드와인 잔",
    "화이트와인 잔",
    "샴페인잔",
    "샴페인 잔",
    "와인 글라스",
    "와인글라스",
    "와인오프너",
    "와인 오프너",
    "와인셀러",
    "와인 냉장고",
    "와인렉",
    "와인 랙",
    "레드와인 식초",
    "화이트와인 식초",
    "발사믹",
    "맥주효모",
    "논알콜",
    "무알콜",
    "0.0%",
    "비알콜",
    "제로맥주",
    "하이볼잔",
    "하이볼 잔",
    "하이볼 글라스",
    "맥주잔",
    "맥주 잔",
    "위스키잔",
    "위스키 잔",
    "소주잔",
    "소주 잔",
    "와인색",
    "버건디",
)

# 3) 담배/전자담배 (담배사업법)
TOBACCO_KEYWORDS = (
    "전자담배",
    "아이코스",
    "히츠",
    "테리아",
    "릴 하이브리드",
    "담배",
    "니코틴 액상",
)

# 4) 의료기기 (의료기기법 - 판매업 미신고 판매 금지)
MEDICAL_DEVICE_KEYWORDS = (
    "의료기기",
    "혈압계",
    "혈당계",
    "혈당측정기",
    "혈당스틱",
    "귀적외선 체온계",
    "적외선 체온계",
    "체온계",
    "네블라이저",
    "보청기",
    "콘택트렌즈",
    "써클렌즈",
    "도수렌즈",
    "도수 안경",
    "임신테스트기",
    "배란테스트기",
    "자가진단키트",
    "창상피복재",
    "저주파 치료기",
    "저주파 자극기",
    "적외선 조사기",
    "안마의료기",
    "의료용 압박스타킹",
)

# 5) 건강기능식품 (건강기능식품에 관한 법률 - 영리 목적 반복 리셀 금지, 자가소비 잔여분 연 10회/30만원 한도)
HEALTH_SUPPLEMENT_KEYWORDS = (
    "비타민",
    "오메가3",
    "오메가-3",
    "rtg오메가",
    "유산균",
    "프로바이오틱스",
    "락토핏",
    "센트룸",
    "오쏘몰",
    "밀크씨슬",
    "밀크시슬",
    "루테인",
    "지아잔틴",
    "콘드로이친",
    "글루코사민",
    "마그네슘",
    "칼슘",
    "아연",
    "철분",
    "엽산",
    "코엔자임",
    "프로폴리스",
    "달맞이꽃",
    "종자유",
    "감마리놀렌산",
    "홍삼",
    "인삼",
    "침향",
    "콜라겐",
    "효소",
    "카무트",
    "크릴오일",
    "영양제",
    "건강기능식품",
    "멀티비타민",
    "비오틴",
    "msm",
    "보스웰리아",
    "쏘팔메토",
    "가르시니아",
    "카테킨",
    "테아닌",
    "아르기닌",
    "글루타치온",
)

# 6) 의약외품 / 화장품 / 대용량 식품 소분 금지 주의
QUASI_DRUG_KEYWORDS = ("치약", "가글", "구강청결제", "생리대", "탐폰", "마스크", "손소독제", "염색약", "탈모샴푸")


def evaluate_legal_compliance(
    name: str,
    category: str = "",
    subcategory: str = "",
    costco_url: str = "",
    description: str = "",
) -> ComplianceCheck:
    """당근마켓 등 C2C 개인간 거래 시 법령 위반 소지 여부를 판별해 경고 정보 반환."""
    text_lower = f"{name} {category} {subcategory} {description}".lower()
    name_lower = (name or "").lower()
    cat_lower = f"{category} {subcategory}".lower()
    url_lower = (costco_url or "").lower()

    # 1) 의약품 (약사법 - 전면 금지)
    for kw in MEDICINE_KEYWORDS:
        if kw in name_lower or (kw in text_lower and kw in ("의약품", "일반의약품", "전문의약품")):
            return ComplianceCheck(
                level="PROHIBITED",
                badge="⛔ 의약품 판매금지",
                law="약사법",
                message=(
                    f"의약품('{kw}')은 약사법상 온라인·당근마켓 개인간 거래가 전면 금지되어 있으며, "
                    "판매 시 형사처벌 대상이 될 수 있습니다."
                ),
            )

    # 2) 주류 (주세법 - 전면 금지)
    has_safe_alcohol_context = any(safe in name_lower for safe in ALCOHOL_SAFE_PHRASES)
    if not has_safe_alcohol_context:
        if any(seg in url_lower for seg in ALCOHOL_URL_SEGMENTS):
            return ComplianceCheck(
                level="PROHIBITED",
                badge="⛔ 주류 판매금지",
                law="주세법",
                message="주류는 주세법상 개인간 거래 및 온라인 재판매가 엄격히 금지되어 있습니다.",
            )
        for kw in ALCOHOL_KEYWORDS:
            if kw in name_lower:
                return ComplianceCheck(
                    level="PROHIBITED",
                    badge="⛔ 주류 판매금지",
                    law="주세법",
                    message=f"주류('{kw}')는 주세법상 개인간 재판매가 금지된 품목입니다.",
                )

    # 3) 담배/전자담배 (담배사업법 - 전면 금지)
    for kw in TOBACCO_KEYWORDS:
        if kw in name_lower:
            return ComplianceCheck(
                level="PROHIBITED",
                badge="⛔ 담배류 판매금지",
                law="담배사업법",
                message=f"담배·전자담배('{kw}')는 담배사업법상 온라인 및 개인간 거래가 금지되어 있습니다.",
            )

    # 4) 의료기기 (의료기기법 - 미신고 판매 금지)
    for kw in MEDICAL_DEVICE_KEYWORDS:
        if kw in name_lower:
            return ComplianceCheck(
                level="PROHIBITED",
                badge="⛔ 의료기기 판매금지",
                law="의료기기법",
                message=(
                    f"의료기기('{kw}')는 의료기기 판매업 신고 없이 당근마켓 등 개인간 거래로 판매할 수 없습니다."
                ),
            )

    # 5) 건강기능식품 (조건부 허용 · 영리 반복 리셀 법령 위반 주의!)
    if (
        "건강기능식품" in cat_lower
        or "/healthsupplement" in url_lower
        or any(kw in name_lower for kw in HEALTH_SUPPLEMENT_KEYWORDS)
    ):
        return ComplianceCheck(
            level="CAUTION",
            badge="⚠️ 건기식 리셀주의",
            law="건강기능식품에 관한 법률",
            message=(
                "건강기능식품 개인간 거래는 자가소비 잔여분에 한해 미개봉·소비기한 6개월 이상·연 10회/누적 30만원 이하만 허용됩니다. "
                "영리 목적 반복 리셀 시 건강기능식품판매업 영업신고 없이 판매하면 법령 위반 소지가 있습니다."
            ),
        )

    # 6) 화장품 / 의약외품 (소분·개봉 판매 금지 주의)
    if (
        "뷰티" in cat_lower
        or "화장품" in cat_lower
        or any(kw in name_lower for kw in QUASI_DRUG_KEYWORDS)
    ):
        return ComplianceCheck(
            level="CAUTION",
            badge="⚠️ 소분·개봉 금지",
            law="화장품법 / 약사법",
            message=(
                "화장품·의약외품 미개봉 완제품 거래는 가능하나, 대용량 세트를 뜯어 소분 판매하거나 "
                "개봉·증정용 샘플을 판매하는 행위는 화장품법·약사법 위반 소지가 있습니다."
            ),
        )

    # 7) 상온 가공식품 (원포장 소분 금지 주의)
    if "상온식품" in cat_lower or "식품" in cat_lower or "/grocery" in url_lower:
        return ComplianceCheck(
            level="CAUTION",
            badge="⚠️ 원포장 미개봉만",
            law="식품위생법",
            message=(
                "가공식품은 소비기한이 남은 미개봉 원포장 상태만 거래 가능하며, "
                "대용량 포장을 뜯어 낱개 소분 판매 시 식품위생법 위반 소지가 있습니다."
            ),
        )

    return ComplianceCheck(
        level="NONE",
        badge="",
        law="",
        message="",
    )
