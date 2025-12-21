#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
测试邮件配置的环境变量设置
"""

import os
import sys

# 添加项目路径
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from conf import conf

print("=" * 60)
print("邮件配置测试")
print("=" * 60)

# 测试读取环境变量
mail_receiver = conf.get_mail_receiver()
mail_code = conf.get_mail_code()

print(f"\n从环境变量读取的配置：")
print(f"  MAIL_RECEIVER: {'已设置' if mail_receiver else '未设置'}")
if mail_receiver:
    print(f"    值: {mail_receiver}")
print(f"  MAIL_CODE: {'已设置' if mail_code else '未设置'}")
if mail_code:
    print(f"    值: {'*' * len(mail_code)} (已隐藏)")

# 测试设置环境变量
print(f"\n测试设置环境变量...")
test_receiver = "test@icloud.com"
test_code = "test-app-password"

conf.set_mail_receiver(test_receiver)
conf.set_mail_code(test_code)

print(f"  设置 MAIL_RECEIVER = {test_receiver}")
print(f"  设置 MAIL_CODE = {test_code}")

# 验证设置
new_receiver = conf.get_mail_receiver()
new_code = conf.get_mail_code()

print(f"\n验证设置结果：")
print(f"  读取到的 MAIL_RECEIVER: {new_receiver}")
print(f"  读取到的 MAIL_CODE: {new_code}")

if new_receiver == test_receiver and new_code == test_code:
    print(f"\n✅ 测试通过！环境变量配置正常工作")
else:
    print(f"\n❌ 测试失败！")

print("\n" + "=" * 60)
print("提示：")
print("1. 环境变量仅在当前进程中有效")
print("2. 若要永久保存，请设置系统环境变量或使用 .env 文件")
print("3. 详见 MAIL_CONFIG.md 文档")
print("=" * 60)

