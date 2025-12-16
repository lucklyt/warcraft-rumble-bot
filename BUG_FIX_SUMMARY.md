# Bug Fix Summary

## Issues Fixed

### Issue 1: AttributeError in Table Row Processing
**Error:** `'str' object has no attribute 'get'`

**Root Cause:** 
The `fight_rows` list was getting corrupted with string values instead of dictionaries, causing the table rendering to fail when trying to call `.get()` on string objects.

**Fix Applied:**
1. Added validation in `conf.py::set_line_up()` to filter out non-dictionary items before processing
2. Modified `app_cfg_ui.py::add_fight_row()` to use `table.add_rows([new_row])` which properly updates both the data and UI
3. Added validation in `app_cfg_ui.py::delete_fight_row()` to ensure only dictionary objects are processed

### Issue 2: Logging Handler Client Disconnection
**Error:** `Client has been deleted but is still being used`

**Root Cause:**
The custom `LogElementHandler` was trying to push log messages to a NiceGUI element after the client had disconnected, causing AttributeError and RuntimeError exceptions during UI updates.

**Fix Applied:**
Enhanced the `LogElementHandler.emit()` method to:
1. Check if the client still has an active socket connection before pushing logs
2. Silently catch and ignore `AttributeError` and `RuntimeError` exceptions that occur during client disconnection
3. Continue to handle other exceptions through the normal error handling mechanism

### Issue 3: UI Not Updating After Adding Unit
**Error:** 添加单位后，配置文件更新了，但是UI没更新

**Root Cause:**
The `add_fight_row()` function was modifying the `fight_rows` list directly and calling `table.update()`, but NiceGUI's table component requires using `table.add_rows()` method to properly synchronize both the underlying data and the UI display. Additionally, `add_rows()` expects a list parameter, not a single dictionary.

**Fix Applied:**
Modified `add_fight_row()` to use `table.add_rows([new_row])` which:
1. Automatically appends the new row to the `fight_rows` list (since the table is bound to it)
2. Updates the UI display immediately
3. Accepts a list parameter (wrapped in `[]`)

## Files Modified

### 1. `/conf/conf.py`
```python
def set_line_up(line_up):
    # Filter out any non-dictionary items to prevent errors
    line_up = [unit for unit in line_up if isinstance(unit, dict)]
    for unit in line_up:
        if not unit.get('order', None):
            unit.pop('order', None)
    data["line_up"] = line_up
    save_file()
    log.debug("set line up %s", line_up)
```

### 2. `/app_cfg_ui.py`

**Logging Handler:**
```python
def emit(self, record: logging.LogRecord) -> None:
    try:
        msg = self.format(record)
        # Check if the element and client still exist before pushing
        if hasattr(self.element, 'client') and self.element.client and not self.element.client.has_socket_connection:
            return
        self.element.push(msg)
    except (AttributeError, RuntimeError):
        # Silently ignore errors when client is disconnected
        pass
    except Exception:
        self.handleError(record)
```

**Add Fight Row:**
```python
# 添加战队配置
new_row = {'name': fight_name.value, 'talent': fight_talent.value,
           'order': fight_order.value}
# 使用 add_rows 方法会自动添加到 fight_rows 并更新UI
table.add_rows([new_row])

# 保存战队配置
conf.set_line_up(fight_rows)
```

**Delete Fight Row:**
```python
def delete_fight_row(e: events.GenericEventArguments) -> None:
    # 删除战队配置
    fight_rows[:] = [row for row in fight_rows if isinstance(row, dict) and row.get('name') != e.args.get('name')]
    # 保存战队配置
    conf.set_line_up(fight_rows)
    # 更新单位选项
    if e.args.get('name'):
        fight_name_options.append(e.args['name'])
    refresh_bond_option()
    fight_name.set_options(fight_name_options)
    fight_name.value = e.args.get('name')
    fight_talent.value = e.args.get('talent')
    table.update()
```

## Testing

Comprehensive test suites were created to verify:
1. Dictionary filtering in `set_line_up()` (`test_fix.py`)
2. Dictionary validation in `delete_fight_row()` (`test_fix.py`)
3. Logging handler resilience to client disconnection (`test_fix.py`)
4. UI update after adding/deleting units (`test_ui_update.py`)

All tests pass successfully.

## Prevention

These fixes add defensive programming practices:
- Type checking with `isinstance()`
- Safe dictionary access with `.get()` instead of direct key access
- Connection state checking before UI operations
- Graceful exception handling for known disconnection scenarios
- Proper use of NiceGUI table API (`add_rows()` with list parameter)

This makes the application more resilient to edge cases and prevents crashes from corrupted data or disconnected clients.

