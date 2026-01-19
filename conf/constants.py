# cython: language_level=3
"""
游戏内坐标、区域和常量定义
"""

# 屏幕基础分辨率
BASE_WIDTH = 1080
BASE_HEIGHT = 1920
CENTER_X = BASE_WIDTH / 2

# -----------------------------------------------------------------------------
# 界面区域 (Area) - 格式: (x1, y1, x2, y2) 或 (x1, y1, x2, y2) 相对坐标
# -----------------------------------------------------------------------------

# 任务选择区域 (相对于中心点的偏移)
# 原代码: task_name_areas = [(-540, 1258, -180, 1437), (-180, 1258, 180, 1437), (180, 1258, 540, 1437)]
TASK_NAME_AREAS = [
    (-540, 1258, -180, 1437),
    (-180, 1258, 180, 1437),
    (180, 1258, 540, 1437)
]

# 经验值数字区域
# 原代码: img = source.crop((adb_helper.base_width / 2 , 550, adb_helper.base_width / 2 + 250, 624))
EXP_NUMBER_AREA = (0, 550, 250, 624)  # 相对中心点 x 的偏移

# 经验值单位名称区域
# 原代码: img = source.crop((adb_helper.base_width / 2 - 150, 1269, adb_helper.base_width / 2 + 150, 1439))
EXP_UNIT_NAME_AREA = (-150, 1269, 150, 1439) # 相对中心点 x 的偏移

# 结算经验值区域
# 原代码: img = source.crop((adb_helper.base_width / 2 - 240, 1525, adb_helper.base_width / 2 + 240, 1628))
SETTLEMENT_EXP_AREA = (-240, 1525, 240, 1628) # 相对中心点 x 的偏移

# 鱼人时间检测区域
# 原代码: img = gamer.crop_image(img, (320, 1848), (1037, 1892))
FISH_TIME_CHECK_AREA = (320, 1848, 1037, 1892)

# H5 页面关闭检测区域
# 原代码: img = gamer.crop_image(source, (0, 0), (adb_helper.base_width, 156))
H5_CLOSE_CHECK_AREA = (0, 0, BASE_WIDTH, 156)


# -----------------------------------------------------------------------------
# 文本查找范围 (Y-Range) - 格式: (y_min, y_max)
# -----------------------------------------------------------------------------

# 主界面标题 "竞技"
# 原代码: return gamer.find_text_either(source, "竞技", y_min=1513, y_max=1900)
MAIN_TITLE_Y_RANGE = (1513, 1900)

# 任务 "领取" 按钮
# 原代码: if not gamer.find_text_touch(source, "领取", y_min=1435, y_max=1545):
TASK_CLAIM_Y_RANGE = (1435, 1545)

# PVP 界面 "竞技" 按钮
# 原代码: if gamer.find_text_touch(source, "竞技", y_min=1513, y_max=1658):
PVP_BUTTON_Y_RANGE = (1513, 1658)

# 匹配队列文本
# 原代码: if gamer.find_text_touch(source, "队列",y_min=1000):
MATCH_QUEUE_Y_MIN = 1000


# -----------------------------------------------------------------------------
# 点击坐标 (Point) - 格式: (x, y)
# -----------------------------------------------------------------------------

# 单位奖励选择 (中间位置)
# 原代码: gamer.touch((adb_helper.base_width / 2, 1555))
UNIT_REWARD_SELECT_POS = (CENTER_X, 1555)

# 经验值选择 (左侧单位)
# 原代码: gamer.touch((adb_helper.base_width / 2 - 250, 770))
EXP_CHOOSE_LEFT_POS = (CENTER_X - 250, 770)


# -----------------------------------------------------------------------------
# 滑动操作 (Slide) - 格式: ((x1, y1), (x2, y2))
# -----------------------------------------------------------------------------

# 冬幕节任务选择滑动
# 原代码: gamer.slide(((adb_helper.base_width / 2, 1500), (adb_helper.base_width / 2, 900)))
WINTER_TASK_SLIDE = ((CENTER_X, 1500), (CENTER_X, 900))


# -----------------------------------------------------------------------------
# 其他常量
# -----------------------------------------------------------------------------

# 孤光任务最大尝试次数
ARCLIGHT_TASK_MAX_TRY_COUNT = 20

# 连胜失败阈值 (PVE)
CONTINUES_VICTORY_THRESHOLD = 5

# -----------------------------------------------------------------------------
# 战斗部署相关 (Battle Placement)
# -----------------------------------------------------------------------------

# 基地防御点Y坐标
BASE_DEFENSE_Y = 1200

# 部署位置偏移 (相对于中心点)
# (x_offset, y_offset)
PLACEMENT_POS_OFFSETS = [
    (-240, 0),    # 左侧防御点 (relative to BASE_DEFENSE_Y) ->  (CENTER_X - 240, BASE_DEFENSE_Y)
    (0, -250),    # 中间防御点 (relative to BASE_DEFENSE_Y) ->  (CENTER_X, BASE_DEFENSE_Y - 250)
    (240, 0)      # 右侧防御点 (relative to BASE_DEFENSE_Y) ->  (CENTER_X + 240, BASE_DEFENSE_Y)
]

# 有效放置位置检查阈值
VALID_PLAY_X_OFFSET = 520  # 左右边界偏移
VALID_PLAY_Y_TOP = 188     # 顶部边界
VALID_PLAY_Y_BOTTOM = 1555 # 底部边界

# 随机放置卡牌Y坐标
RANDOM_PLACEMENT_CARD_Y = 1678

