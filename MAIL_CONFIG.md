# 邮件配置说明

## 安全性改进

为了避免敏感信息泄露，邮箱账号和授权码已改为使用**环境变量**存储，而不是写入配置文件。

## 配置方法

### 方法1：在终端中设置环境变量（临时）

```bash
# macOS/Linux (fish shell)
set -x MAIL_RECEIVER "your-email@icloud.com"
set -x MAIL_CODE "your-app-specific-password"

# 然后运行程序
python main.py
```

### 方法2：在 fish 配置文件中设置（永久）

编辑 `~/.config/fish/config.fish` 文件，添加：

```bash
# 邮件配置
set -x MAIL_RECEIVER "your-email@icloud.com"
set -x MAIL_CODE "your-app-specific-password"
```

保存后重新加载配置：
```bash
source ~/.config/fish/config.fish
```

### 方法3：使用 .env 文件（推荐）

1. 在项目根目录创建 `.env` 文件（确保添加到 .gitignore）
2. 添加以下内容：
```
MAIL_RECEIVER=your-email@icloud.com
MAIL_CODE=your-app-specific-password
```

3. 在程序启动前加载（需要安装 python-dotenv）：
```bash
pip install python-dotenv
```

4. 在 main.py 开头添加：
```python
from dotenv import load_dotenv
load_dotenv()
```

### 方法4：通过 UI 界面设置

程序运行后，在配置界面输入邮箱和授权码，会自动保存到环境变量中（仅在当前进程有效）。

## iCloud 邮箱配置

### SMTP 服务器配置
- **服务器地址**: smtp.mail.me.com
- **端口**: 587
- **加密方式**: STARTTLS

### 获取应用专用密码

1. 访问 [appleid.apple.com](https://appleid.apple.com)
2. 登录后进入"安全"部分
3. 点击"生成密码"（在"应用专用密码"下）
4. 输入标签名称（如"Warcraft Bot"）
5. 复制生成的密码，填入 MAIL_CODE

## 向后兼容

如果环境变量未设置，程序会尝试从 `conf/app.yaml` 文件中读取配置（不推荐）：

```yaml
notify:
  mail:
    receiver: your-email@icloud.com
    code: your-app-specific-password
```

⚠️ **注意**: 建议尽快迁移到环境变量方式，避免敏感信息提交到版本控制系统。

## 安全建议

1. ✅ 使用环境变量存储敏感信息
2. ✅ 确保 `.env` 文件已添加到 `.gitignore`
3. ✅ 定期更换应用专用密码
4. ❌ 不要将敏感信息硬编码在代码中
5. ❌ 不要将包含敏感信息的配置文件提交到 Git

