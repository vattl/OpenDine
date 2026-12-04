"""Frozen bounded resilience contract for observed real exit0 invalid query output.
No test claims to explain the original MySQL client anomaly or accept absent rows.
"""
import importlib.util
from pathlib import Path
import unittest

spec=importlib.util.spec_from_file_location('recovery_query_retry',Path(__file__).parents[1]/'mysql_recovery.py')
r=importlib.util.module_from_spec(spec); spec.loader.exec_module(r)

class QueryRetryTest(unittest.TestCase):
    def test_query_bounded_readonly_retry(self):
        real=b'<resultset><row><field name="id">7</field><field name="note" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:nil="true"/><field name="empty"/><field name="precise">1234567890123456789012.12345678</field></row></resultset>'
        class Output(r.Client):
            def __init__(self,outputs): self.outputs=list(outputs); self.calls=0
            def run(self,*args,**kwargs):
                self.calls+=1
                if not self.outputs: raise AssertionError('query exceeded bounded attempts')
                output=self.outputs.pop(0)
                if output is None: raise r.RecoveryError('controlled official-client failure')
                return output
        expected=[{'id':'7','note':None,'empty':'','precise':'1234567890123456789012.12345678'}]
        for first in [b'',b'<resultset>',b'<unexpected/>']:
            client=Output([first,real])
            try: observed=client.query('SELECT * FROM `orders`','fixture')
            except r.RecoveryError: observed='FAILED_WITHOUT_VALIDATED_RETRY'
            self.assertEqual(expected,observed,'internal read query must return only validated second-attempt rows after transient invalid output')
            self.assertEqual(2,client.calls)
        for outputs in [[b'',b''],[b'<unexpected/>',b'<resultset>']]:
            client=Output(outputs)
            with self.assertRaises(r.RecoveryError): client.query('SHOW TRIGGERS','fixture')
            self.assertEqual(2,client.calls,'invalid retry must fail after exactly two attempts')
        client=Output([b'<resultset/>'])
        self.assertEqual([],client.query('SELECT * FROM `empty_table`','fixture'))
        self.assertEqual(1,client.calls,'valid empty XML is already successful')
        for sql in ['INSERT INTO t VALUES(1)','SELECT dangerous_function()','SELECT * FROM `orders`; DELETE FROM orders','SELECT * FROM `orders` INTO OUTFILE "/tmp/file"']:
            client=Output([b'',real])
            with self.assertRaises(r.RecoveryError): client.query(sql,'fixture')
            self.assertEqual(1,client.calls,'unapproved SQL must never be retried')
        client=Output([None,real])
        with self.assertRaises(r.RecoveryError): client.query('SELECT * FROM `orders`','fixture')
        self.assertEqual(1,client.calls,'nonzero client failures are not output parsing retries')

if __name__=='__main__': unittest.main()
