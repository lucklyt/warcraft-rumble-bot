# "竞技" 文本识别问题修复

## 问题描述
OCR 识别结果中明明包含 "竞技" 文本，但 `find_text_either` 函数返回 False，无法找到该文本。

## 根本原因
在 `warcraft.py` 的 `is_main_title()` 函数中，调用 `find_text_either` 时设置了 Y 坐标过滤范围：

```python
# 原代码
return gamer.find_text_either(source, "竞技", y_min=1513, y_max=1658)
```

但从 OCR 日志可以看到，"竞技" 文本的实际位置是：
```python
{
    'text': '竞技',
    'score': 0.9882551431655884,
    'position': array([
        [1147, 1756],  # 左上角: x=1147, y=1756
        [1293, 1748],  # 右上角
        [1299, 1835],  # 右下角: x=1299, y=1835
        [1152, 1843]   # 左下角
    ], dtype=float32)
}
```

**关键点：**
- "竞技" 的 Y 坐标范围：**1756 ~ 1835**
- 代码设置的过滤范围：y_min=1513, **y_max=1658**
- 过滤条件：`y_bottom <= y_max` 即 `1835 <= 1658` = **False** ❌

因此 "竞技" 被过滤掉了！

## 过滤逻辑说明

`find_text_either` 的 Y 坐标过滤逻辑：
```python
y_min_ok = not y_min or y_min <= y_top        # y_min <= position[0][1]
y_max_ok = not y_max or y_bottom <= y_max      # position[2][1] <= y_max
```

对于 "竞技"：
- `y_top` = position[0][1] = **1756**
- `y_bottom` = position[2][1] = **1835**
- `y_min_ok` = 1513 <= 1756 = **True** ✓
- `y_max_ok` = 1835 <= 1658 = **False** ❌

因为 `y_max_ok` 为 False，所以 "竞技" 没有通过过滤。

## 解决方案

### 1. 更新 Y 坐标范围（已修复）
在 `warcraft.py` 第 86-88 行：

```python
def is_main_title():
    # 竞技文本的实际位置大约在 y: 1756-1835，所以调整 y_max 到 1900 以确保能匹配到
    return gamer.find_text_either(source, "竞技", y_min=1513, y_max=1900)
```

### 2. 增强调试信息（已添加）
在 `script_helper.py` 的 `find_text_either` 函数中添加了详细的调试日志：
- 输出搜索的目标文本和 Y 坐标范围
- 输出找到的文本匹配数量
- 输出每个匹配项的 Y 坐标和过滤条件结果
- 输出最终是否找到目标

现在运行时会看到类似的日志：
```
[DEBUG] find_text_either searching for targets: ('竞技',), y_min=1513, y_max=1900
[DEBUG] find_text_either: target '竞技' found in 1 OCR results
[DEBUG]   text='竞技', y_top=1756, y_bottom=1835, y_min_ok=True, y_max_ok=True
[DEBUG] find_text_either: found '竞技', returning True
```

## 可能的原因
Y 坐标不匹配可能是由于：
1. **屏幕分辨率改变** - 设备更换或分辨率设置变化
2. **游戏界面更新** - 游戏版本更新导致界面布局变化
3. **缩放比例不同** - DPI 设置或模拟器缩放比例改变
4. **原始坐标错误** - 原来的坐标设置就是基于错误的测量

## 建议
1. **动态检测** - 考虑不使用 Y 坐标过滤，或使用更宽松的范围
2. **配置化** - 将坐标范围放到配置文件中，便于调整
3. **自适应** - 首次运行时自动检测文本位置并保存

## 修改的文件
- ✅ `/emulator/warcraft.py` - 更新 `is_main_title()` 的 y_max 值
- ✅ `/emulator/script_helper.py` - 增强 `find_text_either()` 的调试信息

## 测试
修复后，"竞技" 文本应该能够正常识别了。可以通过查看日志确认：
```
[DEBUG] find_text_either: found '竞技', returning True
```

