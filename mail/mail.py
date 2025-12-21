# cython: language_level=3

from conf.conf import log
from email.mime.text import MIMEText
from smtplib import SMTP


def send_email(subject, message, reviver,code):
    try:
        user = reviver
        password = code
        # 邮件内容
        msg = MIMEText(message, 'plain', _charset="utf-8")
        # 邮件主题描述
        msg["Subject"] = subject
        msg['from'] = "{} <{}>".format("arclight", user)
        with SMTP(host="smtp.mail.me.com", port=587) as smtp:
            smtp.ehlo()  # 识别服务器
            smtp.starttls()  # 启动 TLS 加密
            smtp.ehlo()  # 再次识别
            # 登录发邮件服务器
            smtp.login(user=user, password=password)
            # 实际发送、接收邮件配置
            smtp.sendmail(from_addr=user, to_addrs=[reviver], msg=msg.as_string())
            smtp.quit()
    except Exception as e:
        log.error("send email failed {}".format(e))
