# 快速开始：邮件配置

## 1. 创建 .env 文件

```bash
cp .env.example .env
```

## 2. 获取 iCloud 应用专用密码

访问 https://appleid.apple.com → 安全 → 生成密码

## 3. 编辑 .env 文件

```bash
MAIL_RECEIVER=your-email@icloud.com
MAIL_CODE=xxxx-xxxx-xxxx-xxxx
```

## 4. 测试配置

```bash
python test_mail_send.py
```

## 5. 运行程序

```bash
python main.py
```

---

**注意**: 
- ✅ .env 文件已加入 .gitignore，不会被提交
- ✅ 授权码是应用专用密码，不是账号密码
- ✅ 邮件配置文件中的敏感信息已清除

**更多详情**: 查看 MAIL_CONFIG.md 和 MAIL_SECURITY_FIX.md

