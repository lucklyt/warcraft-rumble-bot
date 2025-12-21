# 邮件配置安全改进总结

## 已完成的工作

### 1. 修复 SSL 错误 ✅
- **问题**: `[SSL: WRONG_VERSION_NUMBER] wrong version number`
- **原因**: 使用 `SMTP_SSL` 连接 587 端口导致协议不匹配
- **解决**: 使用 `SMTP` + `starttls()` 方式连接 587 端口
- **文件**: `mail/mail.py`

### 2. 环境变量配置 ✅
- **修改**: 邮箱配置从 YAML 文件改为环境变量存储
- **文件**: `conf/conf.py`
- **功能**:
  - `get_mail_receiver()` - 优先从环境变量读取
  - `get_mail_code()` - 优先从环境变量读取
  - `set_mail_receiver()` - 写入环境变量
  - `set_mail_code()` - 写入环境变量
  - 保持向后兼容（如环境变量未设置，回退到配置文件）

### 3. 自动加载 .env 文件 ✅
- **添加**: `python-dotenv` 库支持
- **文件**: 
  - `conf/conf.py` - 自动加载 .env 文件
  - `requirements.darwin.txt` - 添加依赖
  - `requirements.linux.txt` - 添加依赖
  - `requirements.win.txt` - 添加依赖

### 4. 安全配置 ✅
- **创建**: `.env.example` - 配置示例文件
- **更新**: `.gitignore` - 确保 .env 文件不被提交
- **清理**: `conf/app.yaml` - 移除敏感信息

### 5. 工具脚本 ✅
- **test_mail_config.py** - 测试环境变量配置
- **test_mail_send.py** - 测试邮件发送功能
- **migrate_mail_config.py** - 配置迁移工具

### 6. 文档 ✅
- **MAIL_CONFIG.md** - 详细的配置说明文档

## 使用方法

### 方法 1: 使用 .env 文件（推荐）

1. 复制示例文件：
```bash
cp .env.example .env
```

2. 编辑 `.env` 文件，填入真实配置：
```bash
MAIL_RECEIVER=your-email@icloud.com
MAIL_CODE=your-app-specific-password
```

3. 运行程序（自动加载 .env）：
```bash
python main.py
```

### 方法 2: 使用环境变量

```bash
# fish shell
set -x MAIL_RECEIVER "your-email@icloud.com"
set -x MAIL_CODE "your-app-specific-password"
python main.py
```

### 方法 3: 通过 UI 界面

程序运行后，在配置界面输入邮箱和授权码（保存到当前进程的环境变量）。

## 测试验证

### 测试配置：
```bash
python test_mail_config.py
```

### 测试发送：
```bash
python test_mail_send.py
```

### 迁移旧配置：
```bash
python migrate_mail_config.py
```

## iCloud 邮箱配置

### SMTP 设置
- 服务器: `smtp.mail.me.com`
- 端口: `587`
- 加密: `STARTTLS`

### 获取应用专用密码
1. 访问 https://appleid.apple.com
2. 登录后进入"安全"部分
3. 点击"生成密码"
4. 输入标签名称（如"Warcraft Bot"）
5. 复制生成的密码

## 安全优势

✅ **敏感信息不会被提交到 Git**
- .env 文件已添加到 .gitignore
- 配置文件中的敏感信息已清除

✅ **环境变量更安全**
- 进程结束后自动清除
- 不会留存在磁盘文件中

✅ **向后兼容**
- 如未设置环境变量，仍可从配置文件读取
- 渐进式迁移，不影响现有用户

## 注意事项

⚠️ **不要提交 .env 文件到版本控制系统**
⚠️ **定期更换应用专用密码**
⚠️ **确保 .gitignore 包含 .env**

## 测试结果

✅ 配置读取测试通过
✅ 环境变量设置测试通过
✅ 邮件发送测试通过
✅ SSL 错误已解决

---
修改日期: 2025-12-21
修改人: GitHub Copilot

