#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
测试邮件发送功能
"""

import os
import sys

# 添加项目路径
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from conf import conf
from mail import mail

print("=" * 60)
print("邮件发送测试")
print("=" * 60)

# 检查配置
receiver = conf.get_mail_receiver()
code = conf.get_mail_code()

if not receiver or not code:
    print("\n❌ 错误：邮件配置未设置！")
    print("\n请先配置环境变量：")
    print("  export MAIL_RECEIVER='your-email@icloud.com'")
    print("  export MAIL_CODE='your-app-specific-password'")
    print("\n或者创建 .env 文件（参考 .env.example）")
    sys.exit(1)

print(f"\n邮件配置：")
print(f"  接收者: {receiver}")
print(f"  授权码: {'*' * 10} (已隐藏)")

print(f"\n正在发送测试邮件...")

# 发送测试邮件
subject = "Warcraft Rumble Bot - 测试邮件"
message = """
这是一封测试邮件。

如果你收到这封邮件，说明邮件配置成功！

配置信息：
- SMTP 服务器: smtp.mail.me.com
- 端口: 587
- 加密方式: STARTTLS

祝游戏愉快！
"""

try:
    mail.send_email(subject, message, receiver, code)
    print(f"\n✅ 邮件发送成功！")
    print(f"\n请检查邮箱 {receiver} 是否收到测试邮件")
except Exception as e:
    print(f"\n❌ 邮件发送失败：{e}")
    print("\n可能的原因：")
    print("1. 授权码不正确（需要使用应用专用密码，而非账号密码）")
    print("2. 网络连接问题")
    print("3. iCloud 邮箱未启用 SMTP 服务")
    print("\n请访问 https://appleid.apple.com 生成应用专用密码")

print("=" * 60)

