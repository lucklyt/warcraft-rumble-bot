#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
将配置文件中的邮箱信息迁移到 .env 文件
"""

import os
import sys
import yaml

# 添加项目路径
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

conf_path = "conf/app.yaml"
env_file = ".env"
env_example = ".env.example"

print("=" * 60)
print("邮箱配置迁移工具")
print("=" * 60)

# 检查配置文件是否存在
if not os.path.exists(conf_path):
    print(f"\n❌ 配置文件不存在: {conf_path}")
    sys.exit(1)

# 读取配置文件
try:
    with open(conf_path, encoding="utf-8") as f:
        data = yaml.load(f, Loader=yaml.FullLoader)
except Exception as e:
    print(f"\n❌ 读取配置文件失败: {e}")
    sys.exit(1)

# 获取邮箱配置
notify = data.get("notify", {})
mail_config = notify.get("mail", {})
receiver = mail_config.get("receiver", "")
code = mail_config.get("code", "")

if not receiver and not code:
    print("\n📝 配置文件中没有邮箱配置，无需迁移")
    print("\n请直接使用环境变量或 .env 文件配置：")
    print(f"  cp {env_example} {env_file}")
    print(f"  编辑 {env_file} 填入你的邮箱配置")
    sys.exit(0)

print(f"\n发现配置文件中的邮箱配置：")
if receiver:
    print(f"  接收者: {receiver}")
if code:
    print(f"  授权码: {'*' * len(code)} (已隐藏)")

# 检查 .env 文件是否存在
if os.path.exists(env_file):
    print(f"\n⚠️  警告: {env_file} 文件已存在")
    choice = input("是否覆盖？(y/n): ").strip().lower()
    if choice != 'y':
        print("取消迁移")
        sys.exit(0)

# 创建 .env 文件
try:
    with open(env_file, 'w', encoding='utf-8') as f:
        f.write("# 邮件配置\n")
        f.write("# 从 conf/app.yaml 迁移而来\n\n")
        if receiver:
            f.write(f"MAIL_RECEIVER={receiver}\n")
        if code:
            f.write(f"MAIL_CODE={code}\n")
    print(f"\n✅ 成功创建 {env_file} 文件")
except Exception as e:
    print(f"\n❌ 创建 .env 文件失败: {e}")
    sys.exit(1)

# 询问是否从配置文件中删除邮箱配置
print(f"\n是否从配置文件 {conf_path} 中删除邮箱配置？")
print("（推荐删除，避免敏感信息泄露）")
choice = input("删除？(y/n): ").strip().lower()

if choice == 'y':
    try:
        # 删除邮箱配置
        if "mail" in notify:
            notify["mail"] = {"receiver": "", "code": ""}

        # 保存配置文件
        with open(conf_path, 'w', encoding='utf-8') as f:
            yaml.dump(data, f, encoding='utf-8', allow_unicode=True, sort_keys=False)

        print(f"✅ 已从 {conf_path} 中清除邮箱配置")
    except Exception as e:
        print(f"❌ 清除配置失败: {e}")

print("\n" + "=" * 60)
print("迁移完成！")
print("=" * 60)
print("\n后续步骤：")
print(f"1. 确保 {env_file} 文件已添加到 .gitignore")
print(f"2. 运行 'python test_mail_send.py' 测试邮件发送")
print(f"3. 如需修改配置，编辑 {env_file} 文件")
print("\n注意：.env 文件仅在本地有效，不要提交到版本控制系统！")
print("=" * 60)

