"""家属协同契约（spec 6.4）。"""

from typing import List, Optional

from pydantic import BaseModel, Field


class BindRequest(BaseModel):
    """家属绑定老人（按老人账号用户名）。"""

    elder_username: str = Field(min_length=1, max_length=64)


class BindResponse(BaseModel):
    elder_id: str
    elder_username: str
    created: bool = False


class ElderItem(BaseModel):
    elder_id: str
    elder_username: str


class ElderListResponse(BaseModel):
    items: List[ElderItem] = Field(default_factory=list)


class UnbindResponse(BaseModel):
    removed: bool = False


class PrivacySettingResponse(BaseModel):
    share_itinerary: bool = False
    share_summary: bool = False


class PrivacyUpdateRequest(BaseModel):
    """两个开关均可选，只更新传入字段。"""

    share_itinerary: Optional[bool] = None
    share_summary: Optional[bool] = None


class ElderOverviewResponse(BaseModel):
    elder_id: str
    elder_username: str
    protected: bool = True
    share_itinerary: bool = False
    share_summary: bool = False
    summaries: List[str] = Field(default_factory=list)