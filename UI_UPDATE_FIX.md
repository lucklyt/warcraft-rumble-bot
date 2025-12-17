# UI更新问题修复说明

## 问题描述
添加单位后，配置文件更新了，但是UI没更新

## 根本原因
在 `add_fight_row()` 函数中，代码使用了错误的方式来更新表格：
```python
# ❌ 错误的方式
fight_rows.append(new_row)
table.update()
```

这种方式虽然修改了数据列表，但 NiceGUI 的表格组件无法正确检测到变化并更新UI。

## 解决方案
使用 NiceGUI 提供的 `table.add_rows()` API 来添加行：
```python
# ✅ 正确的方式
table.add_rows([new_row])
```

### 关键点：
1. **参数类型**：`add_rows()` 接受一个**列表**参数，即使只添加一行也要用 `[new_row]` 而不是 `new_row`
2. **自动同步**：`add_rows()` 会自动：
   - 将新行添加到 `fight_rows` 列表（因为表格绑定到这个列表）
   - 更新UI显示
3. **无需手动 append**：不需要先 `append()` 再调用 `add_rows()`，这会导致重复添加

## 修改的文件
`/Users/liuyang/PycharmProjects/warcraft-rumble-bot/app_cfg_ui.py`

### 修改前（第238-241行）：
```python
new_row = {'name': fight_name.value, 'talent': fight_talent.value,
           'order': fight_order.value}
fight_rows.append(new_row)
table.update()
```

### 修改后：
```python
new_row = {'name': fight_name.value, 'talent': fight_talent.value,
           'order': fight_order.value}
# 使用 add_rows 方法会自动添加到 fight_rows 并更新UI
table.add_rows([new_row])
```

## 测试验证
创建了测试文件 `test_ui_update.py` 验证修复：
- ✅ 添加单位后列表正确更新
- ✅ 删除单位后列表正确更新
- ✅ 类型验证正确工作

## 使用建议
在其他地方如果需要更新 NiceGUI 表格，也应该遵循相同的模式：

### 添加行：
```python
table.add_rows([new_row])  # 单行
table.add_rows([row1, row2, row3])  # 多行
```

### 删除行：
```python
# 修改绑定的列表，然后调用 update()
rows[:] = [row for row in rows if condition]
table.update()
```

### 更新行：
```python
# 直接修改绑定列表中的字典
rows[index]['field'] = new_value
table.update()
```

## 参考
- NiceGUI Table 文档: https://nicegui.io/documentation/table
- 本次修复的详细说明: BUG_FIX_SUMMARY.md

